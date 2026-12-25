# Android Material Icon Registry Triage

This document catalogs Android Material icon names currently used under `app/src/main/kotlin/app/linkpoint/viewer/ui/` that sit outside `app/src/main/design-tokens/icon-registry.v1.json` (163 canonical semantic keys).

Before migrating a screen from the shrinking `tools/ci/raw_material_icons_allowlist/` shards to `LinkpointIcons`, triage any out-of-registry icon it uses into one of three buckets:

1. **Consolidate to an existing canonical `LinkpointIcons` key** (synonyms or non-Filled variants).
2. **Keep LTR-locked spatial controls** (`LayoutDirection.Ltr` strafe/axis controls that must never mirror in RTL).
3. **Propose an upstream addition to `linkpoint-design/docs/icon-registry.v1.json`** and re-sync `app/src/main/design-tokens/icon-registry.v1.json` + `./gradlew :app:generateDesignTokens`.

- **Unique Material icon names in UI**: 287 (110 covered by `icon-registry.v1.json`, 177 outside)

## 1. Synonyms & Non-Filled Variants (Consolidate Immediately)

| Material Icon | Call Sites | Triage Disposition |
| --- | ---: | --- |
| `ChevronRight` | 2 | Use `LinkpointIcons.Nav.ChevronRight` (`AutoMirrored.Filled.KeyboardArrowRight`) |
| `ExitToApp` | 4 | Use `LinkpointIcons.System.Logout` (`AutoMirrored.Filled.Logout`) |
| `OutlinedPerson` | 1 | Use `LinkpointIcons.Avatar.Profile` with surface/primary tint differentiation |
| `StarBorder` | 3 | Use `LinkpointIcons.Action.Favorite` with surface/primary tint differentiation |
| `StarOutline` | 1 | Use `LinkpointIcons.Action.Favorite` with surface/primary tint differentiation |

## 2. Spatial / LTR-Locked Controls (Preserve `LayoutDirection.Ltr`)

| Material Icon | Call Sites | Triage Disposition |
| --- | ---: | --- |
| `KeyboardDoubleArrowLeft` | 2 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |
| `KeyboardDoubleArrowRight` | 2 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |
| `SwapHoriz` | 8 | Preserve explicit `LayoutDirection.Ltr` spatial semantics (do not RTL-mirror) |

## 3. Domain-Specific Android UI Icons Pending Upstream Registry Review

| Material Icon | Call Sites | Triage Status |
| --- | ---: | --- |
| `Clear` | 35 | Pending `linkpoint-design` semantic key assignment |
| `Place` | 35 | Pending `linkpoint-design` semantic key assignment |
| `ExpandMore` | 32 | Pending `linkpoint-design` semantic key assignment |
| `Stop` | 30 | Pending `linkpoint-design` semantic key assignment |
| `ErrorOutline` | 27 | Pending `linkpoint-design` semantic key assignment |
| `ExpandLess` | 26 | Pending `linkpoint-design` semantic key assignment |
| `Chat` | 23 | Pending `linkpoint-design` semantic key assignment |
| `CheckCircle` | 22 | Pending `linkpoint-design` semantic key assignment |
| `CloudUpload` | 22 | Pending `linkpoint-design` semantic key assignment |
| `CameraAlt` | 21 | Pending `linkpoint-design` semantic key assignment |
| `OpenInNew` | 21 | Pending `linkpoint-design` semantic key assignment |
| `RemoveCircleOutline` | 20 | Pending `linkpoint-design` semantic key assignment |
| `DeleteSweep` | 18 | Pending `linkpoint-design` semantic key assignment |
| `Public` | 15 | Pending `linkpoint-design` semantic key assignment |
| `ArrowDropDown` | 13 | Pending `linkpoint-design` semantic key assignment |
| `QrCode2` | 13 | Pending `linkpoint-design` semantic key assignment |
| `RestartAlt` | 13 | Pending `linkpoint-design` semantic key assignment |
| `Animation` | 12 | Pending `linkpoint-design` semantic key assignment |
| `ArrowDownward` | 12 | Pending `linkpoint-design` semantic key assignment |
| `BugReport` | 12 | Pending `linkpoint-design` semantic key assignment |
| `CenterFocusStrong` | 12 | Pending `linkpoint-design` semantic key assignment |
| `TouchApp` | 12 | Pending `linkpoint-design` semantic key assignment |
| `DeleteOutline` | 11 | Pending `linkpoint-design` semantic key assignment |
| `Security` | 11 | Pending `linkpoint-design` semantic key assignment |
| `ViewInAr` | 11 | Pending `linkpoint-design` semantic key assignment |
| `MicOff` | 10 | Pending `linkpoint-design` semantic key assignment |
| `AttachMoney` | 9 | Pending `linkpoint-design` semantic key assignment |
| `Call` | 9 | Pending `linkpoint-design` semantic key assignment |
| `PhotoLibrary` | 9 | Pending `linkpoint-design` semantic key assignment |
| `RecordVoiceOver` | 9 | Pending `linkpoint-design` semantic key assignment |
| `Gamepad` | 8 | Pending `linkpoint-design` semantic key assignment |
| `LockOpen` | 8 | Pending `linkpoint-design` semantic key assignment |
| `ArrowForward` | 7 | Pending `linkpoint-design` semantic key assignment |
| `ArrowUpward` | 7 | Pending `linkpoint-design` semantic key assignment |
| `BookmarkAdd` | 7 | Pending `linkpoint-design` semantic key assignment |
| `GraphicEq` | 7 | Pending `linkpoint-design` semantic key assignment |
| `EventSeat` | 6 | Pending `linkpoint-design` semantic key assignment |
| `Gavel` | 6 | Pending `linkpoint-design` semantic key assignment |
| `Pause` | 6 | Pending `linkpoint-design` semantic key assignment |
| `ShoppingCart` | 6 | Pending `linkpoint-design` semantic key assignment |
| `Badge` | 5 | Pending `linkpoint-design` semantic key assignment |
| `Brush` | 5 | Pending `linkpoint-design` semantic key assignment |
| `ContentPaste` | 5 | Pending `linkpoint-design` semantic key assignment |
| `Face` | 5 | Pending `linkpoint-design` semantic key assignment |
| `MusicNote` | 5 | Pending `linkpoint-design` semantic key assignment |
| `NoteAdd` | 5 | Pending `linkpoint-design` semantic key assignment |
| `QrCodeScanner` | 5 | Pending `linkpoint-design` semantic key assignment |
| `SelectAll` | 5 | Pending `linkpoint-design` semantic key assignment |
| `SmartToy` | 5 | Pending `linkpoint-design` semantic key assignment |
| `Sort` | 5 | Pending `linkpoint-design` semantic key assignment |
| `ViewList` | 5 | Pending `linkpoint-design` semantic key assignment |
| `WarningAmber` | 5 | Pending `linkpoint-design` semantic key assignment |
| `AddBox` | 4 | Pending `linkpoint-design` semantic key assignment |
| `AddCircleOutline` | 4 | Pending `linkpoint-design` semantic key assignment |
| `AddLocationAlt` | 4 | Pending `linkpoint-design` semantic key assignment |
| `Cameraswitch` | 4 | Pending `linkpoint-design` semantic key assignment |
| `CloudDone` | 4 | Pending `linkpoint-design` semantic key assignment |
| `HealthAndSafety` | 4 | Pending `linkpoint-design` semantic key assignment |
| `Landscape` | 4 | Pending `linkpoint-design` semantic key assignment |
| `OpenInFull` | 4 | Pending `linkpoint-design` semantic key assignment |
| `Redo` | 4 | Pending `linkpoint-design` semantic key assignment |
| `TravelExplore` | 4 | Pending `linkpoint-design` semantic key assignment |
| `Upload` | 4 | Pending `linkpoint-design` semantic key assignment |
| `AutoFixHigh` | 3 | Pending `linkpoint-design` semantic key assignment |
| `CalendarMonth` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Checklist` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Compare` | 3 | Pending `linkpoint-design` semantic key assignment |
| `ControlCamera` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Dangerous` | 3 | Pending `linkpoint-design` semantic key assignment |
| `DirectionsRun` | 3 | Pending `linkpoint-design` semantic key assignment |
| `DocumentScanner` | 3 | Pending `linkpoint-design` semantic key assignment |
| `FlightTakeoff` | 3 | Pending `linkpoint-design` semantic key assignment |
| `GroupAdd` | 3 | Pending `linkpoint-design` semantic key assignment |
| `HourglassEmpty` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Language` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Nfc` | 3 | Pending `linkpoint-design` semantic key assignment |
| `NotificationsActive` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Outbox` | 3 | Pending `linkpoint-design` semantic key assignment |
| `People` | 3 | Pending `linkpoint-design` semantic key assignment |
| `PlaylistAdd` | 3 | Pending `linkpoint-design` semantic key assignment |
| `RadioButtonUnchecked` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Reply` | 3 | Pending `linkpoint-design` semantic key assignment |
| `RotateRight` | 3 | Pending `linkpoint-design` semantic key assignment |
| `SkipNext` | 3 | Pending `linkpoint-design` semantic key assignment |
| `SwitchAccount` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Transform` | 3 | Pending `linkpoint-design` semantic key assignment |
| `Vibration` | 3 | Pending `linkpoint-design` semantic key assignment |
| `CallEnd` | 2 | Pending `linkpoint-design` semantic key assignment |
| `CenterFocusWeak` | 2 | Pending `linkpoint-design` semantic key assignment |
| `ChatBubbleOutline` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Colorize` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Crop` | 2 | Pending `linkpoint-design` semantic key assignment |
| `DarkMode` | 2 | Pending `linkpoint-design` semantic key assignment |
| `DoNotDisturbOn` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Event` | 2 | Pending `linkpoint-design` semantic key assignment |
| `FiberManualRecord` | 2 | Pending `linkpoint-design` semantic key assignment |
| `FindReplace` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Hearing` | 2 | Pending `linkpoint-design` semantic key assignment |
| `HourglassBottom` | 2 | Pending `linkpoint-design` semantic key assignment |
| `KeyOff` | 2 | Pending `linkpoint-design` semantic key assignment |
| `LockReset` | 2 | Pending `linkpoint-design` semantic key assignment |
| `ManageAccounts` | 2 | Pending `linkpoint-design` semantic key assignment |
| `OndemandVideo` | 2 | Pending `linkpoint-design` semantic key assignment |
| `PanoramaPhotosphere` | 2 | Pending `linkpoint-design` semantic key assignment |
| `PlayCircle` | 2 | Pending `linkpoint-design` semantic key assignment |
| `RestoreFromTrash` | 2 | Pending `linkpoint-design` semantic key assignment |
| `ScreenRotation` | 2 | Pending `linkpoint-design` semantic key assignment |
| `SortByAlpha` | 2 | Pending `linkpoint-design` semantic key assignment |
| `StopCircle` | 2 | Pending `linkpoint-design` semantic key assignment |
| `SwapVert` | 2 | Pending `linkpoint-design` semantic key assignment |
| `SyncProblem` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Unarchive` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Water` | 2 | Pending `linkpoint-design` semantic key assignment |
| `Wifi` | 2 | Pending `linkpoint-design` semantic key assignment |
| `AlignHorizontalCenter` | 1 | Pending `linkpoint-design` semantic key assignment |
| `AlignHorizontalLeft` | 1 | Pending `linkpoint-design` semantic key assignment |
| `AlignHorizontalRight` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Apps` | 1 | Pending `linkpoint-design` semantic key assignment |
| `AudioFile` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Audiotrack` | 1 | Pending `linkpoint-design` semantic key assignment |
| `AutoFixNormal` | 1 | Pending `linkpoint-design` semantic key assignment |
| `BatterySaver` | 1 | Pending `linkpoint-design` semantic key assignment |
| `BluetoothAudio` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CallMade` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CallReceived` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Cancel` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Cast` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CastConnected` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CheckBoxOutlineBlank` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ClearAll` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CloseFullscreen` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ClosedCaption` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Cloud` | 1 | Pending `linkpoint-design` semantic key assignment |
| `CommentsDisabled` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ConfirmationNumber` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ContactPage` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Dialpad` | 1 | Pending `linkpoint-design` semantic key assignment |
| `DragIndicator` | 1 | Pending `linkpoint-design` semantic key assignment |
| `FilterList` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Fingerprint` | 1 | Pending `linkpoint-design` semantic key assignment |
| `FlashOn` | 1 | Pending `linkpoint-design` semantic key assignment |
| `FlipToFront` | 1 | Pending `linkpoint-design` semantic key assignment |
| `FolderCopy` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Forum` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Fullscreen` | 1 | Pending `linkpoint-design` semantic key assignment |
| `FullscreenExit` | 1 | Pending `linkpoint-design` semantic key assignment |
| `GppBad` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Headphones` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Headset` | 1 | Pending `linkpoint-design` semantic key assignment |
| `HelpOutline` | 1 | Pending `linkpoint-design` semantic key assignment |
| `LabelOff` | 1 | Pending `linkpoint-design` semantic key assignment |
| `LightMode` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Lightbulb` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Minimize` | 1 | Pending `linkpoint-design` semantic key assignment |
| `MoreTime` | 1 | Pending `linkpoint-design` semantic key assignment |
| `NearMe` | 1 | Pending `linkpoint-design` semantic key assignment |
| `NetworkCheck` | 1 | Pending `linkpoint-design` semantic key assignment |
| `PauseCircle` | 1 | Pending `linkpoint-design` semantic key assignment |
| `PhoneMissed` | 1 | Pending `linkpoint-design` semantic key assignment |
| `PictureInPictureAlt` | 1 | Pending `linkpoint-design` semantic key assignment |
| `SaveAlt` | 1 | Pending `linkpoint-design` semantic key assignment |
| `SaveAs` | 1 | Pending `linkpoint-design` semantic key assignment |
| `SdStorage` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Sell` | 1 | Pending `linkpoint-design` semantic key assignment |
| `SkipPrevious` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Smartphone` | 1 | Pending `linkpoint-design` semantic key assignment |
| `Straighten` | 1 | Pending `linkpoint-design` semantic key assignment |
| `VideocamOff` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ViewSidebar` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ZoomIn` | 1 | Pending `linkpoint-design` semantic key assignment |
| `ZoomOut` | 1 | Pending `linkpoint-design` semantic key assignment |
