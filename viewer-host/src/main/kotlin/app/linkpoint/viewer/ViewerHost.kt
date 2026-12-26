package app.linkpoint.viewer

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import app.linkpoint.core.ChatSessionScope
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.LookAtPrivacyPolicy
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.OutboundChatFlushReport
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.OutboundChatTarget
import app.linkpoint.core.OutgoingTypingSettings
import app.linkpoint.core.QueuedChatMessage
import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.TransportRecoveryTrigger
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.AvatarPrefetchHooks
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.CacheLocationChangeResult
import app.linkpoint.core.cache.CacheOverview
import app.linkpoint.core.cache.CachingHttp
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.chat.AutoReplaceList
import app.linkpoint.core.chat.BoundedTranslationCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.chat.EmojiDictionary
import app.linkpoint.core.chat.OocBracketStyle
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.chat.UnreadSliceCapture
import app.linkpoint.core.classifyDeviceTier
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.AvatarComplexitySummary
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.DrawnFaceDiagnostics
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsAnalyzer
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginTransportException
import app.linkpoint.core.login.LoginValidationException
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationRuleEngine
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.LoadUrlValidationResult
import app.linkpoint.core.model.LoadUrlValidator
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BeaconCategory
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.FaceRetargetResult
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.core.scene.PoseRetargetResult
import app.linkpoint.core.scene.PoseTimelineKeyframe
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.AoSlotConfig
import app.linkpoint.core.tools.AoStepDirection
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.LovenseApiResult
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.PoseStandController
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.core.tools.PoseStandState
import app.linkpoint.core.tools.PoseStandTransition
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.core.tools.ViewerUriAction
import app.linkpoint.core.tools.ZhaoAoImportResult
import app.linkpoint.core.tools.ZhaoAoNotecardParser
import app.linkpoint.core.voice.IncomingVoiceCall
import app.linkpoint.core.voice.VoiceProcessingSettings
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncController
import app.linkpoint.viewer.appfunctions.AppFunctionsSyncSnapshot
import app.linkpoint.viewer.appfunctions.PlatformAppFunctionStateBackend
import app.linkpoint.viewer.audio.AndroidHeadsetRouteDetector
import app.linkpoint.viewer.audio.AndroidSpokenReadoutTtsEngine
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.CommuteBriefingController
import app.linkpoint.viewer.audio.CommuteBriefingStrings
import app.linkpoint.viewer.audio.HeadTrackingHub
import app.linkpoint.viewer.audio.HeadTrackingStatus
import app.linkpoint.viewer.audio.InventorySoundPreviewController
import app.linkpoint.viewer.audio.LocalUiSounds
import app.linkpoint.viewer.audio.NotificationTonePreviewController
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.SoundController
import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.audio.SoundRadarVoiceCaption
import app.linkpoint.viewer.audio.SpokenReadoutCoordinator
import app.linkpoint.viewer.audio.SpokenReadoutDialogStrings
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundPolicy
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.calendar.EventReminderStore
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.chat.ChatAiModelGovernance
import app.linkpoint.viewer.chat.ChatIntelligenceController
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.chat.ChatTranslationError
import app.linkpoint.viewer.chat.MlKitChatIntelligenceEngine
import app.linkpoint.viewer.chat.MlKitChatTranslationEngine
import app.linkpoint.viewer.chat.SharedPreferencesTranslationModelLruStore
import app.linkpoint.viewer.chat.TranslationModelGovernance
import app.linkpoint.viewer.data.AvatarOverrideCodec
import app.linkpoint.viewer.data.AvatarOverrideRecord
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedNotecardIndexEntry
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.CameraBookmarkCodec
import app.linkpoint.viewer.data.ChatHistoryHydrator
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.ChatLogWindow
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.GestureSoundboardStore
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.data.GroupChatSilenceState
import app.linkpoint.viewer.data.GroupNoticeDigestCacheStore
import app.linkpoint.viewer.data.GroupNoticeDigestSnapshot
import app.linkpoint.viewer.data.GroupSilenceDuration
import app.linkpoint.viewer.data.GroupSilenceRule
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudOverlayPaddingPreset
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.NotecardDraftStore
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxLoadResult
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncCoordinator
import app.linkpoint.viewer.data.OfflineOutboxSyncException
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.OfflineOutboxSyncGateway
import app.linkpoint.viewer.data.OfflineOutboxSyncReport
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.OutfitColorPalette
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.OutfitWearHistory
import app.linkpoint.viewer.data.PerformanceDeckStore
import app.linkpoint.viewer.data.PersistedGroupSilence
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RentLeaseStore
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.ScriptDialogShortcutsStore
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.SettingsImportResult
import app.linkpoint.viewer.data.SettingsRollbackSnapshot
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.data.SpatialPinStore
import app.linkpoint.viewer.data.StreamBookmark
import app.linkpoint.viewer.data.StreamingCacheController
import app.linkpoint.viewer.data.StudioBuildSyncGatewayResult
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.data.TrackJournalStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.alwaysShowFriends
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.autoAcceptFriendTp
import app.linkpoint.viewer.data.autoAwayOnBackground
import app.linkpoint.viewer.data.autoAwayTimeoutSeconds
import app.linkpoint.viewer.data.autoResponseEnabled
import app.linkpoint.viewer.data.autoResponseMessage
import app.linkpoint.viewer.data.autoResponseMutedEnabled
import app.linkpoint.viewer.data.autoResponseMutedMessage
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabled
import app.linkpoint.viewer.data.autoResponseNonFriendsMessage
import app.linkpoint.viewer.data.autoSendDictatedChat
import app.linkpoint.viewer.data.avatarPhysicsDetail
import app.linkpoint.viewer.data.awayMessage
import app.linkpoint.viewer.data.batterySaverEnabled
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricPaymentThresholdLinden
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.busyAutoDeclineInventory
import app.linkpoint.viewer.data.busyAutoDeclineTp
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDecline
import app.linkpoint.viewer.data.busyMessage
import app.linkpoint.viewer.data.cameraPermissionRequested
import app.linkpoint.viewer.data.chatAiDigestEnabled
import app.linkpoint.viewer.data.chatAiDigestUnreadThreshold
import app.linkpoint.viewer.data.chatAiOptOutThreadIds
import app.linkpoint.viewer.data.chatAiSmartReplyAutoSend
import app.linkpoint.viewer.data.chatAiSmartReplyEnabled
import app.linkpoint.viewer.data.chatAiWifiOnly
import app.linkpoint.viewer.data.chatAllowMuPose
import app.linkpoint.viewer.data.chatAutoCloseOoc
import app.linkpoint.viewer.data.chatAutoReplaceEnabled
import app.linkpoint.viewer.data.chatAutoSplitLongMessages
import app.linkpoint.viewer.data.chatBarCommandLineEnabled
import app.linkpoint.viewer.data.chatLogsEnabled
import app.linkpoint.viewer.data.chatTranslationAutoThreadIds
import app.linkpoint.viewer.data.chatTranslationLocalAuto
import app.linkpoint.viewer.data.chatTranslationTargetLanguage
import app.linkpoint.viewer.data.chatTranslationWifiOnly
import app.linkpoint.viewer.data.clearAllSavedPasswords
import app.linkpoint.viewer.data.clearChatTranslationTargetLanguageOverride
import app.linkpoint.viewer.data.clearMfaHash
import app.linkpoint.viewer.data.clearRecentPeople
import app.linkpoint.viewer.data.clearSavedPassword
import app.linkpoint.viewer.data.developerModeEnabled
import app.linkpoint.viewer.data.disableCameraConstraints
import app.linkpoint.viewer.data.displayNameFormat
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.drawDistanceMeters
import app.linkpoint.viewer.data.dynamicResolutionEnabled
import app.linkpoint.viewer.data.earsAtCamera
import app.linkpoint.viewer.data.environmentAcousticsEnabled
import app.linkpoint.viewer.data.frameRateCapKey
import app.linkpoint.viewer.data.friendPresenceLocalChat
import app.linkpoint.viewer.data.friendPresenceSound
import app.linkpoint.viewer.data.friendPresenceToast
import app.linkpoint.viewer.data.gamepadRumbleEnabled
import app.linkpoint.viewer.data.gpuSkinningEnabled
import app.linkpoint.viewer.data.handheldGyroEnabled
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.headTrackedSpatialAudio
import app.linkpoint.viewer.data.hudMacroStripVisible
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.inputConfigRaw
import app.linkpoint.viewer.data.isChatTranslationFollowingAppLanguage
import app.linkpoint.viewer.data.keypadModeOverrideEnabled
import app.linkpoint.viewer.data.keywordAlertsEnabled
import app.linkpoint.viewer.data.keywordAlertsHighlightStyle
import app.linkpoint.viewer.data.keywordAlertsIncludeAvatarName
import app.linkpoint.viewer.data.keywordAlertsList
import app.linkpoint.viewer.data.keywordAlertsWatchGroup
import app.linkpoint.viewer.data.keywordAlertsWatchLocal
import app.linkpoint.viewer.data.keywordAlertsWatchPrivateIm
import app.linkpoint.viewer.data.keywordAlertsWholeWords
import app.linkpoint.viewer.data.layoutPackOverrides
import app.linkpoint.viewer.data.loadAoProfile
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.loadAvatarOverrideRecords
import app.linkpoint.viewer.data.loadBuildGridSettings
import app.linkpoint.viewer.data.loadCameraBookmarks
import app.linkpoint.viewer.data.loadCameraRails
import app.linkpoint.viewer.data.loadChatAiOptOutThreadIds
import app.linkpoint.viewer.data.loadChatAutoReplaceLists
import app.linkpoint.viewer.data.loadChatRecentEmojis
import app.linkpoint.viewer.data.loadChatTranslationAutoThreadIds
import app.linkpoint.viewer.data.loadContactSets
import app.linkpoint.viewer.data.loadContacts
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.loadDefaultCreationPermissions
import app.linkpoint.viewer.data.loadFavoriteLandmarkOrder
import app.linkpoint.viewer.data.loadGroupChatMuteRules
import app.linkpoint.viewer.data.loadHudTapMacros
import app.linkpoint.viewer.data.loadKeywordAlertConfig
import app.linkpoint.viewer.data.loadMediaFilterRules
import app.linkpoint.viewer.data.loadMultiHudState
import app.linkpoint.viewer.data.loadProtectedFolderIds
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.loadRlvaTrustPolicy
import app.linkpoint.viewer.data.loadRlvaTrustedOwners
import app.linkpoint.viewer.data.loadRoleplayPersonas
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.loadSavedGraphicsPresets
import app.linkpoint.viewer.data.loadVipFriendIds
import app.linkpoint.viewer.data.loadVoiceProcessingSettings
import app.linkpoint.viewer.data.lodFactor
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.masterVolume
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.maxDrawnObjects
import app.linkpoint.viewer.data.maxTextureDimension
import app.linkpoint.viewer.data.mediaFilterEnabled
import app.linkpoint.viewer.data.mediaOn
import app.linkpoint.viewer.data.mediaVolume
import app.linkpoint.viewer.data.mfaHash
import app.linkpoint.viewer.data.microphonePermissionRequested
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.musicOn
import app.linkpoint.viewer.data.musicVolume
import app.linkpoint.viewer.data.navigationLayoutSettings
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notificationPermissionRequested
import app.linkpoint.viewer.data.notificationToneUri
import app.linkpoint.viewer.data.notifyAppUpdates
import app.linkpoint.viewer.data.notifyChatBubbles
import app.linkpoint.viewer.data.notifyEventReminders
import app.linkpoint.viewer.data.notifyGroupChat
import app.linkpoint.viewer.data.notifyIncomingVoiceCalls
import app.linkpoint.viewer.data.notifyInventoryOffers
import app.linkpoint.viewer.data.notifyLocalChat
import app.linkpoint.viewer.data.notifyMcpApprovals
import app.linkpoint.viewer.data.notifyMissedVoiceCalls
import app.linkpoint.viewer.data.notifyPrivateIm
import app.linkpoint.viewer.data.notifyRadarAlerts
import app.linkpoint.viewer.data.notifyRadarImportanceMigrated
import app.linkpoint.viewer.data.notifyVipFriendIm
import app.linkpoint.viewer.data.notifyWorldAlerts
import app.linkpoint.viewer.data.performanceMonitorEnabled
import app.linkpoint.viewer.data.playTypingAnimation
import app.linkpoint.viewer.data.predictiveTexturePreloading
import app.linkpoint.viewer.data.quickTouchEnabled
import app.linkpoint.viewer.data.radarAlertChatRange
import app.linkpoint.viewer.data.radarAlertDrawDistance
import app.linkpoint.viewer.data.radarAlertLocalChat
import app.linkpoint.viewer.data.radarAlertRegion
import app.linkpoint.viewer.data.radarAlertSound
import app.linkpoint.viewer.data.radarAlertToast
import app.linkpoint.viewer.data.radialPieMenuEnabled
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.removeCustomGrid
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.resolveChatTranslationTargetLanguage
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.data.rlvaOwnerVerificationMode
import app.linkpoint.viewer.data.saveAoProfile
import app.linkpoint.viewer.data.saveAssetBlacklist
import app.linkpoint.viewer.data.saveAvatarOverrideRecords
import app.linkpoint.viewer.data.saveBuildGridSettings
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.data.saveCameraBookmarks
import app.linkpoint.viewer.data.saveCameraRails
import app.linkpoint.viewer.data.saveChatAutoReplaceLists
import app.linkpoint.viewer.data.saveChatRecentEmojis
import app.linkpoint.viewer.data.saveContactSets
import app.linkpoint.viewer.data.saveContacts
import app.linkpoint.viewer.data.saveDefaultCreationPermissions
import app.linkpoint.viewer.data.saveFavoriteLandmarkOrder
import app.linkpoint.viewer.data.saveGroupChatMuteRules
import app.linkpoint.viewer.data.saveHudTapMacros
import app.linkpoint.viewer.data.saveMediaFilterRules
import app.linkpoint.viewer.data.saveMfaHash
import app.linkpoint.viewer.data.saveMultiHudState
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.savePasswordEnabled
import app.linkpoint.viewer.data.saveProtectedFolderIds
import app.linkpoint.viewer.data.saveRecentPeople
import app.linkpoint.viewer.data.saveRlvaTrustPolicy
import app.linkpoint.viewer.data.saveRlvaTrustedOwners
import app.linkpoint.viewer.data.saveRoleplayPersonas
import app.linkpoint.viewer.data.saveSavedGraphicsPresets
import app.linkpoint.viewer.data.saveVipFriendIds
import app.linkpoint.viewer.data.saveVoiceProcessingSettings
import app.linkpoint.viewer.data.savedPassword
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.data.scriptDebugClearOnClose
import app.linkpoint.viewer.data.scriptDebugMirrorToLocalChat
import app.linkpoint.viewer.data.sendImTypingIndicators
import app.linkpoint.viewer.data.sendLocalTypingIndicators
import app.linkpoint.viewer.data.serverDmHistorySyncEnabled
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.shadowResolutionScale
import app.linkpoint.viewer.data.showRenderStats
import app.linkpoint.viewer.data.soundOn
import app.linkpoint.viewer.data.soundRadarMode
import app.linkpoint.viewer.data.soundVolume
import app.linkpoint.viewer.data.spokenReadoutEnabled
import app.linkpoint.viewer.data.spokenReadoutGroupChat
import app.linkpoint.viewer.data.spokenReadoutHeadsetOnly
import app.linkpoint.viewer.data.spokenReadoutLocalChat
import app.linkpoint.viewer.data.spokenReadoutPrivateIm
import app.linkpoint.viewer.data.spokenReadoutRadarAlerts
import app.linkpoint.viewer.data.spokenReadoutRate
import app.linkpoint.viewer.data.spokenReadoutScriptDialogs
import app.linkpoint.viewer.data.spokenReadoutVolume
import app.linkpoint.viewer.data.stereoPreviewEnabled
import app.linkpoint.viewer.data.syncAndroidDndToBusy
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.data.uiInteractionSoundsOn
import app.linkpoint.viewer.data.uiPackAudioThemeEnabled
import app.linkpoint.viewer.data.uiSoundsCameraAndUiOn
import app.linkpoint.viewer.data.uiSoundsChatOn
import app.linkpoint.viewer.data.uiSoundsImAndGroupsOn
import app.linkpoint.viewer.data.uiSoundsInventoryAndCommerceOn
import app.linkpoint.viewer.data.uiSoundsOn
import app.linkpoint.viewer.data.uiSoundsVolume
import app.linkpoint.viewer.data.uiSoundsWorldEventsOn
import app.linkpoint.viewer.data.updateCustomGrid
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.data.vipFriendsSkipAutoReply
import app.linkpoint.viewer.data.voiceHandheldSpeakerDefault
import app.linkpoint.viewer.data.voiceHardwarePttBinding
import app.linkpoint.viewer.data.voicePttEnabled
import app.linkpoint.viewer.data.voicePttToggleMode
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.data.vsyncModeKey
import app.linkpoint.viewer.data.worldHapticsEnabled
import app.linkpoint.viewer.data.worldHapticsIntensity
import app.linkpoint.viewer.data.worldHapticsQuietMode
import app.linkpoint.viewer.data.xrHeadTrackingEnabled
import app.linkpoint.viewer.data.xrIpdMm
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.handoff.AndroidNsdHandoffAdvertiser
import app.linkpoint.viewer.handoff.AndroidNsdHandoffDiscoverer
import app.linkpoint.viewer.handoff.HandoffPayload
import app.linkpoint.viewer.handoff.LocalHandoffCoordinator
import app.linkpoint.viewer.handoff.LocalHandoffReleaseResult
import app.linkpoint.viewer.handoff.LocalHandoffSourceServer
import app.linkpoint.viewer.handoff.PendingHandoffSession
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.land.LandWatchdogController
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutPackSwitcher
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.CastSessionCoordinator
import app.linkpoint.viewer.media.MediaPlayerFactory
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import app.linkpoint.viewer.net.CellularDataSaverMode
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.net.CoilImageHttpGuard
import app.linkpoint.viewer.net.MeteredSessionTrafficTracker
import app.linkpoint.viewer.net.NetworkHandoverCoordinator
import app.linkpoint.viewer.net.OkHttpViewerHttp
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.AppSearchNamespaces
import app.linkpoint.viewer.security.AndroidLoginCredentialGateway
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.LoginCredentialCodec
import app.linkpoint.viewer.security.LoginCredentialGateway
import app.linkpoint.viewer.security.LoginCredentialPolicy
import app.linkpoint.viewer.security.PendingCredentialSave
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.ThemeValidationResult
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.UiEffectsState
import app.linkpoint.viewer.tiles.requestQuickSettingsTilesRefresh
import app.linkpoint.viewer.ui.AppearanceBomPreviewCoordinator
import app.linkpoint.viewer.ui.AppearanceDraftController
import app.linkpoint.viewer.ui.BuildStudioMaterialSwatchSession
import app.linkpoint.viewer.ui.BuildStudioSwatchSessionRegistry
import app.linkpoint.viewer.ui.BuildStudioTab
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryClipboardItem
import app.linkpoint.viewer.ui.InventoryMultiPaneCoordinator
import app.linkpoint.viewer.ui.InventoryNavigationController
import app.linkpoint.viewer.ui.InventoryNavigationHistoryState
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.InventoryUndoCoordinator
import app.linkpoint.viewer.ui.LinkManagerLaunchRequest
import app.linkpoint.viewer.ui.LinkManagerTab
import app.linkpoint.viewer.ui.LocalChatRange
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.PaymentTarget
import app.linkpoint.viewer.ui.PlacesFavoriteReorderLogic
import app.linkpoint.viewer.ui.PlacesTab
import app.linkpoint.viewer.ui.ScriptEditorDraftStore
import app.linkpoint.viewer.ui.SoftKeyHost
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.ui.VoiceActionCoordinator
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.WorldHapticEngine
import app.linkpoint.viewer.update.UpdateController
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.AndroidWebRtcVoiceEngine
import app.linkpoint.viewer.voice.HardwarePttBinding
import app.linkpoint.viewer.voice.HardwarePttKeyRouter
import app.linkpoint.viewer.voice.IncomingCallRingtoneController
import app.linkpoint.viewer.voice.VoiceAudioRoutingState
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.voice.VoiceLiveCaptionController
import app.linkpoint.viewer.voice.VoiceTelecomCoordinator
import app.linkpoint.viewer.voice.createVoiceLiveCaptionController
import app.linkpoint.viewer.voice.dispatchHardwarePttMediaButtonEvent
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionPublisher
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import app.linkpoint.viewer.world.ActiveRenderEngineRegistry
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.DeviceCapabilityProbe
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolution
import app.linkpoint.viewer.world.HudTapMacroResolver
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.MultiHudPersistenceController
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.SavedGraphicsPreset
import app.linkpoint.viewer.world.SavedGraphicsPresetCodec
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SsaoQuality
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.VideoAudioPcmTapProvider
import app.linkpoint.viewer.world.ViewportVideoRecorder
import app.linkpoint.viewer.world.VulkanAutoFallbackLatchCategory
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import okhttp3.ConnectionPool
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

const val LOCAL_GRID_START_TIMEOUT_MS = 10_000L
const val LOCAL_GRID_BACKGROUND_START_MESSAGE =
    "Local Region cannot start while Linkpoint is in the background. Return to the app to resume."

/**
 * Returns true when a [ViewerNotice.Error] represents expected in-progress transient recovery
 * (such as capability restoration probing or a UDP circuit timeout during mobile rebind) that
 * should be recorded silently as a breadcrumb without alert sound or an auto-bug-report.
 */
fun isTransientSessionRecoveryNotice(
    notice: ViewerNotice.Error,
    connectionState: ConnectionState,
): Boolean = notice.transientRecovery ||
    (
        connectionState == ConnectionState.RECONNECTING &&
            (
                notice.typedReason is SessionNoticeReason.CircuitRequestUnanswered ||
                    notice.text == "The simulator did not answer the circuit request"
                )
        )

/**
 * Returns true when a [ViewerNotice.Error] represents expected in-progress transient recovery
 * or an expected Second Life platform limit (such as exceeding the 60-wearable cap) that
 * should be recorded as a breadcrumb rather than filing a `NON_FATAL_ERROR` auto-bug-report.
 */
fun shouldSuppressSessionErrorBugReport(
    notice: ViewerNotice.Error,
    connectionState: ConnectionState,
): Boolean = isTransientSessionRecoveryNotice(notice, connectionState) ||
    notice.typedReason is SessionNoticeReason.MaxWornWearablesExceeded

suspend fun ensureLocalGridReady(
    statusFlow: StateFlow<LocalGridStatus> = LocalGridRuntime.status,
    timeoutMs: Long = LOCAL_GRID_START_TIMEOUT_MS,
    canStartInForeground: Boolean = true,
    backgroundStartMessage: String = LOCAL_GRID_BACKGROUND_START_MESSAGE,
    startTimeoutMessage: (Long) -> String = { seconds ->
        "Local region simulator did not start within $seconds seconds."
    },
    startLocalGrid: () -> Unit,
): LocalGridStatus {
    val current = statusFlow.value
    if (current is LocalGridStatus.Hosting) return current
    if (current is LocalGridStatus.Stopped || current is LocalGridStatus.Failed) {
        if (!canStartInForeground) {
            return LocalGridStatus.Failed(backgroundStartMessage)
        }
        startLocalGrid()
    }
    return withTimeoutOrNull(timeoutMs) {
        statusFlow.first { it is LocalGridStatus.Hosting || it is LocalGridStatus.Failed }
    } ?: LocalGridStatus.Failed(startTimeoutMessage(timeoutMs / 1000))
}

data class ResolvedLoginTarget(
    val grid: Grid,
    val password: String,
)

fun resolveLocalLoginTarget(
    grid: Grid,
    enteredPassword: String,
    readyStatus: LocalGridStatus?,
    activeSecret: String?,
): ResolvedLoginTarget {
    if (grid.key != Grid.LOCAL.key) {
        return ResolvedLoginTarget(grid = grid, password = enteredPassword)
    }
    val hosting = readyStatus as? LocalGridStatus.Hosting
    val effectiveGrid = if (hosting != null) grid.copy(loginUrl = hosting.loginUrl) else grid
    val effectivePassword = if (hosting != null) activeSecret ?: enteredPassword else enteredPassword
    return ResolvedLoginTarget(grid = effectiveGrid, password = effectivePassword)
}

/** What the login screen shows after an attempt. */
sealed class LoginUi {
    data object Idle : LoginUi()
    data object Working : LoginUi()
    data class NeedsMfa(
        val message: String,
        val rejectedCode: Boolean = false,
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()

    data class Failed(
        val message: String,
        val code: String = "login_failed",
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()
}

/**
 * Process-local in-memory login form credential draft preserved across Activity recreation
 * (such as runtime language changes) without writing plaintext passwords to Android
 * `savedInstanceState` bundles or `Prefs`.
 */
data class LoginFormDraft(
    val accountKey: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val passwordEditedManually: Boolean = false,
    val unlockedAccountKey: String? = null,
) {
    fun matchesAccount(currentAccountKey: String): Boolean = accountKey.isNotEmpty() && accountKey == currentAccountKey

    fun hasRestorableState(): Boolean = password.isNotEmpty() || passwordVisible || passwordEditedManually || unlockedAccountKey != null
}

/** Persistent post-disconnect alert shown on [app.linkpoint.viewer.ui.LoginScreen] after an unexpected drop. */
data class DisconnectNotice(
    val reason: String,
    val regionName: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val kicked: Boolean = false,
    val typedReason: DisconnectReason = DisconnectReason.fromLegacyReason(reason, kicked),
) {
    fun formattedDetail(): String {
        val cleanReason = reason.trim().ifBlank { "The simulator stopped responding" }.trimEnd('.')
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
        return if (cleanRegion != null && !cleanReason.contains(cleanRegion, ignoreCase = true)) {
            "$cleanReason in $cleanRegion."
        } else {
            "$cleanReason."
        }
    }
}

/**
 * Controls the login disconnect banner may offer. A kick is
 * acknowledge-only: auto-reconnect is already cancelled and the
 * session must not be resumed from the banner, so neither
 * Reconnect, the dismiss X, nor retained chat is offered — the
 * single Acknowledge control returns to the login form.
 */
data class DisconnectBannerActions(
    val showReconnect: Boolean,
    val showDismiss: Boolean,
    val showAcknowledge: Boolean,
    val showViewChat: Boolean,
)

fun disconnectBannerActions(
    kicked: Boolean,
    hasRetainedChat: Boolean,
): DisconnectBannerActions = if (kicked) {
    DisconnectBannerActions(
        showReconnect = false,
        showDismiss = false,
        showAcknowledge = true,
        showViewChat = false,
    )
} else {
    DisconnectBannerActions(
        showReconnect = true,
        showDismiss = true,
        showAcknowledge = false,
        showViewChat = hasRetainedChat,
    )
}

fun hasRetainedLiveChat(
    chat: List<ChatEntry>,
    groupChat: Map<java.util.UUID, List<GroupChatEntry>>,
    conferenceChat: Map<java.util.UUID, List<ConferenceChatEntry>>,
): Boolean = chat.any { !it.isHistorical } ||
    groupChat.values.any { entries -> entries.any { !it.isHistorical } } ||
    conferenceChat.values.any { it.isNotEmpty() }

/** Hoisted Phototools / Quick-Prefs EEP sky preset and sun orientation state. */
data class PhototoolsSkyState(
    val activePreset: String = "Region",
    val sunAzimuthDeg: Float = 45f,
    val sunElevationDeg: Float = 55f,
    val activeAssetId: UUID? = null,
)

/** Session-scoped clipboard for Build Studio transform copy/paste across prim selections. */
data class BuildTransformClipboard(
    val position: Vec3? = null,
    val size: Vec3? = null,
    val rotationDegrees: Vec3? = null,
)

/** Session-scoped clipboard for Build Studio prim shape and sculpt copy/paste across selections. */
data class BuildShapeClipboard(
    val params: PrimParams? = null,
    val sculpt: SculptInfo? = null,
) {
    val hasShape: Boolean
        get() = params != null
}

/**
 * Application-scoped owner of the live session, so a rotation or a backgrounded activity does not
 * drop the connection. A foreground service keeps the process alive while logged in.
 */
class ViewerHost(
    val app: Application,
    val prefs: Prefs = Prefs(app),
    val bugReporter: AutoBugReporter = AutoBugReporter(app, prefs),
    private val httpOverride: Http? = null,
    initialEndpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    scopeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val renderBackendProbeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    credentialGatewayOverride: LoginCredentialGateway? = null,
    networkMonitorOverride: NetworkMonitor? = null,
    @Volatile
    var notificationIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    companion object {
        /** Default background teardown grace period aligned with `AgentPause` background throttling (~10s). */
        const val DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS: Long = 10_000L

        /** Debounce window coalescing rapid `session.friends` presence emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_FRIENDS_SYNC_DEBOUNCE_MS: Long = 1_000L

        /** Debounce window coalescing rapid landmark/teleport emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_LANDMARKS_SYNC_DEBOUNCE_MS: Long = 300L

        /** Debounce window coalescing rapid outfit/inventory emissions before AppSearch sync. */
        const val DEFAULT_APPSEARCH_OUTFITS_SYNC_DEBOUNCE_MS: Long = 300L

        const val ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD: Int = 32
        const val ASSET_HTTP_MAX_REQUESTS_STANDARD: Int = 64
        const val ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED: Int = 16
        const val ASSET_HTTP_MAX_REQUESTS_CONSTRAINED: Int = 32

        const val CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD: Int = 16
        const val CAPABILITY_HTTP_MAX_REQUESTS_STANDARD: Int = 48
        const val CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED: Int = 8
        const val CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED: Int = 24

        const val EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST: Int = 4
        const val EVENT_QUEUE_HTTP_MAX_REQUESTS: Int = 8

        const val SHARED_HTTP_POOL_MAX_IDLE_STANDARD: Int = 16
        const val SHARED_HTTP_POOL_MAX_IDLE_CONSTRAINED: Int = 8
        const val SHARED_HTTP_POOL_KEEP_ALIVE_MINUTES: Long = 5L

        const val MESH_SCAN_MAX_PRIMS_CONSTRAINED: Int = 64
        const val MESH_SCAN_MAX_REPORTS_CONSTRAINED: Int = 100

        private const val CHANNEL_REGISTRATION_QUEUE_KEY = "__channel_registration__"

        /**
         * Recover from a leftover render-attempt crash marker persisted in [prefs].
         *
         * - When the interrupted attempt used Vulkan (either Auto-Vulkan or explicit Vulkan),
         *   records a [VulkanAutoFallbackLatchCategory.NATIVE_CRASH] latch, keeps Filament active,
         *   steps explicit [FilamentGraphicsApi.VULKAN] down to [FilamentGraphicsApi.AUTO] so the
         *   latch applies, clears the marker, and returns `null` (no legacy GLES revert).
         * - When the interrupted attempt used Filament OpenGL ES or a legacy 2-part marker with
         *   unknown resolved API, reverts [Prefs.renderEngineBackendKey] to
         *   [RenderEngineBackend.OPENGL_ES], persists [Prefs.renderCrashRecoveryNotice], clears
         *   the marker, and returns the interrupted [FilamentGraphicsApi].
         */
        fun recoverInterruptedRenderAttempt(
            prefs: Prefs,
            currentFingerprint: String = Build.FINGERPRINT.orEmpty(),
            currentAppVersion: String = RenderBackendProbe.currentAppVersionToken(),
        ): FilamentGraphicsApi? {
            val attempt = RenderBackendProbe.interruptedRenderAttempt(
                marker = prefs.renderAttemptMarker,
                persistedBackend = RenderEngineBackend.byKey(prefs.renderEngineBackendKey),
            )
            val revertedApi = when {
                attempt == null -> null

                attempt.usedVulkan -> {
                    RenderBackendProbe.recordVulkanAutoFallback(
                        prefs = prefs,
                        currentFingerprint = currentFingerprint,
                        currentAppVersion = currentAppVersion,
                        category = VulkanAutoFallbackLatchCategory.NATIVE_CRASH,
                        detail = RenderBackendProbe.VULKAN_RUNTIME_CRASH_FALLBACK_DETAIL,
                    )
                    prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
                    if (attempt.apiPreference == FilamentGraphicsApi.VULKAN ||
                        FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey) == FilamentGraphicsApi.VULKAN
                    ) {
                        prefs.filamentGraphicsApiKey = FilamentGraphicsApi.AUTO.key
                    }
                    null
                }

                else -> {
                    prefs.renderEngineBackendKey = RenderEngineBackend.OPENGL_ES.key
                    prefs.renderCrashRecoveryNotice = RenderBackendProbe.encodeCrashRecoveryNotice(attempt.apiPreference)
                    attempt.apiPreference
                }
            }
            if (prefs.renderAttemptMarker.isNotEmpty()) {
                prefs.renderAttemptMarker = ""
            }
            return revertedApi
        }
    }

    private val appSearchSyncController by lazy { ViewerHostAppSearchSyncController(this) }
    private val auroraWeatherController by lazy { ViewerHostAuroraWeatherController(this) }
    private val avatarPoserController by lazy { ViewerHostAvatarPoserController(this) }
    private val mcpController by lazy { ViewerHostMcpController(this) }
    private val settingsBackupController by lazy { ViewerHostSettingsBackupController(this) }
    val scope = CoroutineScope(SupervisorJob() + scopeDispatcher + bugReporter.coroutineExceptionHandler)
    val _deviceHardwareProfile = MutableStateFlow(
        ViewerHostBridge.deviceHardwareProfile(app) ?: DeviceCapabilityProbe.probeHardwareProfile(app),
    )

    /** Startup hardware profile (updated asynchronously with cached `GL_RENDERER` off the main thread). */
    val deviceHardwareProfile: StateFlow<DeviceHardwareProfile> = _deviceHardwareProfile.asStateFlow()

    val _deviceTier = MutableStateFlow(prefs.deviceTierDefaults.tier)

    /** Canonical runtime hardware tier observed by Graphics Settings and renderer policies. */
    val deviceTierState: StateFlow<DeviceTier> = _deviceTier.asStateFlow()

    val deviceTier: DeviceTier
        get() = _deviceTier.value
    val recommendedGraphicsPreset: GraphicsPreset
        get() = GraphicsPreset.byKey(DeviceTierDefaults.forTier(_deviceTier.value).recommendedGraphicsPresetKey)

    @Volatile
    var renderBackendProbeJob: kotlinx.coroutines.Job? = null
        private set

    /**
     * Failure thrown by the async render-backend probe / tier reclassification, if any.
     * The probe runs under a [SupervisorJob], so without this record a mid-propagation
     * failure would leave later StateFlows stale with no observable cause.
     */
    @Volatile
    var renderBackendProbeFailure: Throwable? = null
        private set

    /**
     * Connectivity state owner. Production uses a [BasicNetworkMonitor] driven by
     * [AndroidConnectivityObserver]; when [networkMonitorOverride] is supplied (tests)
     * the Android observer is not created at all, so online/offline transitions are
     * solely owner-driven and cannot be flipped by the platform connectivity
     * callbacks (e.g. Robolectric, which has no validated network).
     */
    val networkMonitor: NetworkMonitor = networkMonitorOverride ?: BasicNetworkMonitor()
    private val connectivityObserver: AndroidConnectivityObserver? =
        if (networkMonitorOverride == null) AndroidConnectivityObserver(app, networkMonitor) else null
    val bluetoothAudioMonitor: BluetoothAudioMonitor = BluetoothAudioMonitor(app)
    val carModeMonitor: CarModeMonitor = CarModeMonitor(app)
    val errorRecoveryManager = ErrorRecoveryManager(networkMonitor, scope)

    /** Reactive metered-network state populated by [AndroidConnectivityObserver]. */
    val isMeteredNetwork: StateFlow<Boolean> = networkMonitor.isMetered

    /** User-selected Cellular Data Saver activation policy (`OFF`, `AUTO_ON_METERED`, `ALWAYS_ON`). */
    val cellularDataSaverMode = MutableStateFlow(CellularDataSaverMode.byKey(prefs.cellularDataSaverModeKey))

    /** User-selected Cellular Data Saver texture cap preset (`BALANCED` = 512 px, `STRICT` = 256 px). */
    val cellularDataSaverPreset = MutableStateFlow(CellularDataSaverPreset.byKey(prefs.cellularDataSaverPresetKey))

    /** Optional per-session metered MB budget warning threshold (`0` disables budget warnings). */
    val cellularDataBudgetMb = MutableStateFlow(prefs.cellularDataBudgetMb)

    private val _cellularDataSaverActive = MutableStateFlow(
        CellularDataSaverPolicy.isActive(
            mode = cellularDataSaverMode.value,
            isMeteredNetwork = networkMonitor.isMetered.value,
        ),
    )

    /** True while Cellular Data Saver throttling is actively engaged (either auto-metered or always-on). */
    val cellularDataSaverActive: StateFlow<Boolean> = _cellularDataSaverActive.asStateFlow()

    val meteredTrafficTracker = MeteredSessionTrafficTracker()

    /** Cumulative bytes transferred by this app UID while on a metered network during this session. */
    val meteredSessionBytes: StateFlow<Long> = meteredTrafficTracker.meteredSessionBytes

    private val _cellularBudgetWarningActive = MutableStateFlow(false)

    /** True when [meteredSessionBytes] meets or exceeds the configured [cellularDataBudgetMb] limit. */
    val cellularBudgetWarningActive: StateFlow<Boolean> = _cellularBudgetWarningActive.asStateFlow()

    /** Session-scoped, in-memory FIFO outbox for text chat and IMs composed while reconnecting. */
    val outboundChatQueue = OutboundChatQueue()

    private val updatesDelegate = lazy {
        UpdateController(
            app = app,
            prefs = prefs,
            scope = scope,
            appInForeground = appInForeground,
            doNotDisturb = session.doNotDisturb,
            notifyAppUpdates = notifyAppUpdates,
            freeSpaceProvider = ::queryFreeDiskBytesFor,
            reclaimSpace = { bytesToFree -> caches.reclaimBytes(bytesToFree).bytesFreed },
            minFreeDiskBytesProvider = {
                prefs.cacheMinFreeDiskMb.toLong().coerceAtLeast(0L) * AssetCacheManager.BYTES_PER_MIB
            },
        )
    }

    /** GitHub-release self-updater: launch popup + the Settings manual check. */
    val updates: UpdateController by updatesDelegate
    private val activeEndpointPolicy = java.util.concurrent.atomic.AtomicReference(initialEndpointPolicy)
    private val endpointPolicy = EndpointPolicy.dynamic { activeEndpointPolicy.get() }

    /**
     * Bounded shared [ConnectionPool] reused across the three traffic-class [OkHttpViewerHttp]
     * dispatchers so single-host grids share keep-alive/HTTP2 sockets without multiplying idle
     * sockets or background cleanup threads.
     */
    val sharedHttpConnectionPool: ConnectionPool? = if (httpOverride != null) {
        null
    } else {
        ConnectionPool(
            maxIdleConnections = if (deviceTier == DeviceTier.CONSTRAINED) {
                SHARED_HTTP_POOL_MAX_IDLE_CONSTRAINED
            } else {
                SHARED_HTTP_POOL_MAX_IDLE_STANDARD
            },
            keepAliveDuration = SHARED_HTTP_POOL_KEEP_ALIVE_MINUTES,
            timeUnit = TimeUnit.MINUTES,
        )
    }

    /** Dedicated HTTP client for simulator capability RPCs, login, and legacy materials. */
    val capabilityHttp: Http = httpOverride ?: OkHttpViewerHttp(
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = if (deviceTier == DeviceTier.CONSTRAINED) {
            CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (deviceTier == DeviceTier.CONSTRAINED) {
            CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            CAPABILITY_HTTP_MAX_REQUESTS_STANDARD
        },
        connectionPool = sharedHttpConnectionPool,
    )

    /** Dedicated HTTP client for `EventQueueGet` 45s long-polls so they never occupy capability slots. */
    val eventQueueHttp: Http = httpOverride ?: OkHttpViewerHttp(
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST,
        maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS,
        connectionPool = sharedHttpConnectionPool,
    )

    /** Dedicated HTTP client for CDN asset streaming (textures, meshes, sculpts, materials, anims, sounds, tiles). */
    val assetHttp: Http = httpOverride ?: OkHttpViewerHttp(
        endpointPolicy = endpointPolicy,
        maxRequestsPerHost = if (deviceTier == DeviceTier.CONSTRAINED) {
            ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
        } else {
            ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
        },
        maxRequests = if (deviceTier == DeviceTier.CONSTRAINED) {
            ASSET_HTTP_MAX_REQUESTS_CONSTRAINED
        } else {
            ASSET_HTTP_MAX_REQUESTS_STANDARD
        },
        connectionPool = sharedHttpConnectionPool,
    )

    private val activeHttpClients: List<Http> = buildList {
        for (client in listOf(capabilityHttp, eventQueueHttp, assetHttp)) {
            if (none { it === client }) {
                val _ = add(client)
            }
        }
    }

    fun evictAllHttpIdleConnections() {
        for (client in activeHttpClients) {
            client.evictIdleConnections()
        }
    }

    fun endpointPolicyForGrid(grid: Grid): EndpointPolicy {
        // Per-grid transport policy: cleartext caps / unverified TLS come only
        // from this grid's explicit opt-ins (Grid.allowCleartextCaps /
        // allowInsecureTls; always false for Agni/Aditi). A custom grid the
        // user opted into cleartext may also live on loopback/LAN addresses
        // (typical self-hosted OpenSim), so local endpoints are allowed for
        // that grid only.
        val allowsLocal = grid.key == Grid.LOCAL.key ||
            (grid.isCustom && grid.allowCleartextCaps) ||
            (
                grid.isCustom &&
                    EndpointPolicy.isExplicitLocalUrl(grid.loginUrl) &&
                    runCatching { EndpointPolicy.requireHttpsOrLoopback(grid.loginUrl) }.isSuccess
                )
        return EndpointPolicy.forGrid(
            allowsLocal = allowsLocal,
            allowCleartextCaps = grid.allowCleartextCaps,
            allowInsecureTls = grid.allowInsecureTls,
            tlsFingerprintSha256 = if (grid.isCustom) {
                EndpointPolicy.normalizeTlsFingerprint(grid.tlsFingerprintSha256)
            } else {
                null
            },
        )
    }
    val hasExternalCacheDir: Boolean get() = app.externalCacheDir != null
    private fun resolveCacheRootPath(external: Boolean): File {
        val base = if (external) (app.externalCacheDir ?: app.cacheDir) else app.cacheDir
        return File(base, "linkpoint_cache")
    }
    private fun resolveCacheRoot(external: Boolean): File = resolveCacheRootPath(external).apply { mkdirs() }

    private val initialGrid: Grid = Grid.byKey(prefs.gridKey, prefs.loadCustomGrids())
    private val initialGridCacheKey: String = GridCacheKey.fromGrid(initialGrid).also {
        prefs.activeGridCacheKey = it
    }

    private var streamingCacheRef: StreamingCacheController? = null
    private var soundControllerRef: SoundController? = null

    @Volatile
    private var assetBlacklistStoreRef: AssetBlacklistStore? = null

    @Volatile
    private var griefPanicShieldControllerRef: GriefPanicShieldController? = null
    private var parcelAudioRef: ParcelAudioPlayer? = null
    private val hapticsController = ViewerHostHapticsController(
        app = app,
        prefs = prefs,
        sessionProvider = { session },
        worldInputProvider = { worldInput },
        displayPowerMonitorProvider = { displayPowerMonitor },
        batterySaverEnabledProvider = { batterySaverEnabled.value },
        appInForegroundProvider = { appInForeground.value },
    )
    private val danceDeckController = ViewerHostDanceDeckController(
        sessionProvider = { session },
        hapticsController = hapticsController,
        selfDisplayNameProvider = {
            val selfId = session.selfId
            selfId?.let { session.knownNames.value[it] }?.takeIf { it.isNotBlank() }
                ?: session.selfName?.takeIf { it.isNotBlank() }
                ?: "You"
        },
    )
    private var backgroundCacheRef: BackgroundAssetCacheEngine? = null
    private var webViewStorageRef: GridWebViewStorageManager? = null
    var chatTranslationControllerRef: ChatTranslationController? = null
    private var chatLogStoreRef: ChatLogStore? = null
    private var outfitLookbookStoreRef: OutfitLookbookStore? = null
    private var notecardDraftStoreRef: NotecardDraftStore? = null
    private var trackJournalStoreRef: TrackJournalStore? = null

    @Volatile
    private var snapshotJournalStoreRef: SnapshotJournalStore? = null

    @Volatile
    private var lindenLedgerStoreRef: LindenLedgerStore? = null

    @Volatile
    private var offlineOutboxStoreRef: OfflineOutboxStore? = null

    @Volatile
    private var hopItineraryStoreRef: HopItineraryStore? = null

    @Volatile
    private var rentLeaseStoreRef: RentLeaseStore? = null

    @Volatile
    private var studioLocalAssetStoreRef: StudioLocalAssetStore? = null

    @Volatile
    private var studioBuildSyncManifestStoreRef: FileStudioBuildSyncManifestStore? = null

    @Volatile
    private var offlineInventorySnapshotStoreRef: OfflineInventorySnapshotStore? = null

    @Volatile
    private var groupNoticeDigestCacheStoreRef: GroupNoticeDigestCacheStore? = null

    @Volatile
    private var uiSoundsRef: LocalUiSounds? = null

    @Volatile
    private var spatialPinStoreRef: SpatialPinStore? = null

    @Volatile
    private var performanceDeckStoreRef: PerformanceDeckStore? = null

    private fun queryFreeDiskBytesFor(dir: File): Long {
        var target: File? = dir
        while (target != null && !target.exists()) target = target.parentFile
        val resolved = target ?: app.cacheDir
        val androidReported = runCatching {
            val sm = app.getSystemService(android.os.storage.StorageManager::class.java)
            if (sm != null) {
                sm.getAllocatableBytes(sm.getUuidForPath(resolved))
            } else {
                StatFs(resolved.absolutePath).availableBytes
            }
        }.getOrElse {
            runCatching { StatFs(resolved.absolutePath).availableBytes }.getOrDefault(0L)
        }
        return if (androidReported > 0L) androidReported else resolved.usableSpace.coerceAtLeast(0L)
    }

    private val effectiveInitialExternal: Boolean = prefs.cacheLocationExternal && hasExternalCacheDir

    val caches: AssetCacheManager = AssetCacheManager(
        initialRootDir = resolveCacheRoot(effectiveInitialExternal),
        initialTotalLimitBytes = prefs.cacheTotalLimitMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
        initialPolicy = DiskSpacePolicy(
            minFreeDiskBytes = prefs.cacheMinFreeDiskMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            autoPurgeEnabled = prefs.cacheAutoPurgeEnabled,
        ),
        externalBytesProvider = { bucket ->
            when (bucket) {
                CacheBucket.STREAMING -> streamingCacheRef?.streamingBytesUsed() ?: 0L
                CacheBucket.DOWNLOADS -> streamingCacheRef?.downloadsExtraBytesUsed() ?: 0L
                CacheBucket.SOUNDS -> soundControllerRef?.stagedBytesUsed() ?: 0L
                else -> 0L
            }
        },
        externalClearer = { bucket ->
            when (bucket) {
                CacheBucket.STREAMING -> streamingCacheRef?.clearStreamingCache()
                CacheBucket.DOWNLOADS -> streamingCacheRef?.clearDownloadsExtraCache()
                CacheBucket.SOUNDS -> soundControllerRef?.clearStagedSounds()
                else -> Unit
            }
        },
        externalReclaimer = { bucket, bytesToFree ->
            if (bytesToFree <= 0L) {
                PurgeResult()
            } else {
                when (bucket) {
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.reclaimDownloadsExtraBytes(bytesToFree) ?: PurgeResult()
                    CacheBucket.SOUNDS -> soundControllerRef?.reclaimStagedBytes(bytesToFree) ?: PurgeResult()
                    CacheBucket.STREAMING -> streamingCacheRef?.reclaimStreamingBytes(bytesToFree) ?: PurgeResult()
                    else -> PurgeResult()
                }
            }
        },
        externalAgePurger = { bucket, cutoff ->
            if (cutoff <= 0L) {
                PurgeResult()
            } else {
                when (bucket) {
                    CacheBucket.DOWNLOADS -> streamingCacheRef?.purgeDownloadsExtraOlderThan(cutoff) ?: PurgeResult()
                    CacheBucket.SOUNDS -> soundControllerRef?.purgeStagedOlderThan(cutoff) ?: PurgeResult()
                    CacheBucket.STREAMING -> streamingCacheRef?.purgeStreamingOlderThan(cutoff) ?: PurgeResult()
                    else -> PurgeResult()
                }
            }
        },
        freeSpaceProvider = ::queryFreeDiskBytesFor,
        initialGridKey = initialGridCacheKey,
        initialBucketEnabled = CacheBucket.entries.associateWith { prefs.isCacheBucketEnabled(it) },
        eagerScan = false,
        externalStorageContributors = listOf(
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE,
                purgePriority = -7,
                bytesUsedProvider = {
                    OfflineColladaExportHelper.stagedBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    OfflineColladaExportHelper.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepFilePath = activeColladaStagedExportPath,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP,
                purgePriority = -6,
                bytesUsedProvider = {
                    ViewportVideoRecorder.orphanClipBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    ViewportVideoRecorder.reclaimOrphanClipBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES,
                purgePriority = -5,
                bytesUsedProvider = {
                    InboundShareStager.stagedBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    val activeUpload = pendingInboundUpload.value
                    val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
                    val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
                    InboundShareStager.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepFilePath = activeStagedPath,
                        keepDirPath = activeBatchDir,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL,
                purgePriority = -4,
                bytesUsedProvider = {
                    BulkUploadSpooler.spooledBytesUsed(app.cacheDir)
                },
                reclaimer = { bytesToFree ->
                    BulkUploadSpooler.reclaimStaleBytes(
                        cacheDir = app.cacheDir,
                        bytesToFree = bytesToFree,
                        keepDirPath = activeBulkUploadSpoolDirPath,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                purgePriority = -3,
                bytesUsedProvider = {
                    UpdateController.cachedUpdateBytes(File(app.cacheDir, "updates"))
                },
                reclaimer = { bytesToFree ->
                    if (updatesDelegate.isInitialized()) {
                        updates.reclaimUpdateApks(bytesToFree)
                    } else {
                        UpdateController.reclaimUpdateApks(
                            updatesDir = File(app.cacheDir, "updates"),
                            bytesToFree = bytesToFree,
                        )
                    }
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                purgePriority = -2,
                bytesUsedProvider = {
                    AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "shared"))
                },
                reclaimer = { bytesToFree ->
                    AutoBugReporter.reclaimSharedExports(
                        sharedDir = File(app.cacheDir, "shared"),
                        bytesToFree = bytesToFree,
                        bypassGraceWindow = false,
                    )
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                purgePriority = -1,
                bytesUsedProvider = {
                    uiSoundsRef?.cachedWavBytesUsed()
                        ?: AutoBugReporter.sharedExportsBytesUsed(File(app.cacheDir, "ui_sounds"))
                },
                reclaimer = { bytesToFree ->
                    uiSoundsRef?.reclaimCachedWavs(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                purgePriority = 0,
                snapshotProvider = {
                    val snapshot = webViewStorageRef?.cachedStorageSnapshot()
                    if (snapshot == null) {
                        ExternalStorageSnapshot()
                    } else {
                        ExternalStorageSnapshot(
                            sharedBytes = snapshot.sharedBytes,
                            perGridBytes = snapshot.perGridBytes,
                            sharedReclaimableBytes = 0L,
                        )
                    }
                },
                reclaimer = { bytesToFree ->
                    webViewStorageRef?.reclaimInactiveProfiles(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                purgePriority = 1,
                snapshotProvider = {
                    chatTranslationControllerRef?.externalStorageSnapshot()
                        ?: ExternalStorageSnapshot(sharedReclaimableBytes = 0L)
                },
                reclaimer = { bytesToFree ->
                    chatTranslationControllerRef?.reclaimUnusedLanguagePacksBlocking(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                purgePriority = 2,
                bytesUsedProvider = { MobileMaterialCompiler.cacheSizeBytes(app) },
                reclaimer = { bytesToFree ->
                    MobileMaterialCompiler.reclaimCacheBytes(app, bytesToFree)
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK,
                purgePriority = 3,
                perGridBytesProvider = { outfitLookbookStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    outfitLookbookStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS,
                purgePriority = 4,
                perGridBytesProvider = { snapshotJournalStoreRef?.perGridThumbnailBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    snapshotJournalStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX,
                purgePriority = 5,
                bytesUsedProvider = { AppSearchIndexManager.legacyLocalStorageBytes(app) },
                reclaimer = { bytesToFree ->
                    AppSearchIndexManager.reclaimLegacyLocalStorageBytes(app, bytesToFree)
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_BUG_REPORTS,
                purgePriority = 6,
                bytesUsedProvider = { bugReporter.totalReportsDirBytes() },
                reclaimer = bugReporter::reclaimBytes,
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                purgePriority = 7,
                bytesUsedProvider = { chatLogStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { chatLogStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    chatLogStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
                purgePriority = 8,
                bytesUsedProvider = { notecardDraftStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { notecardDraftStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    notecardDraftStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX,
                purgePriority = 9,
                perGridBytesProvider = { snapshotJournalStoreRef?.perGridIndexBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER,
                purgePriority = 10,
                bytesUsedProvider = { lindenLedgerStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { lindenLedgerStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    lindenLedgerStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX,
                purgePriority = 11,
                perGridBytesProvider = { offlineOutboxStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    offlineOutboxStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_TRACK_JOURNAL,
                purgePriority = 12,
                perGridBytesProvider = { trackJournalStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    trackJournalStoreRef?.reclaimBytes(
                        bytesToFree = bytesToFree,
                        onAccountReclaimed = { reclaimedScope ->
                            parcelAudioRef?.clearInMemoryTrackJournalIfAccountMatches(reclaimedScope)
                        },
                    ) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_INVENTORY_SNAPSHOTS,
                purgePriority = 13,
                bytesUsedProvider = { offlineInventorySnapshotStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { offlineInventorySnapshotStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    offlineInventorySnapshotStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_DIGEST,
                purgePriority = 18,
                bytesUsedProvider = { groupNoticeDigestCacheStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { groupNoticeDigestCacheStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    groupNoticeDigestCacheStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_HOP_ITINERARIES,
                purgePriority = 16,
                bytesUsedProvider = { hopItineraryStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { hopItineraryStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            LocalGridRuntime.studioProjectStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ViewerHostBridge.offlineBuildStudioStorageContributor(app.filesDir) { prefs.deviceTierDefaults },
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_RENT_LEASES,
                purgePriority = 14,
                bytesUsedProvider = { rentLeaseStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { rentLeaseStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES,
                purgePriority = 15,
                bytesUsedProvider = { studioLocalAssetStoreRef?.totalBytesOnDisk() ?: 0L },
                reclaimer = { bytesToFree ->
                    studioLocalAssetStoreRef?.reclaimOrphanTempBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_STUDIO_BUILD_SYNC,
                purgePriority = 17,
                bytesUsedProvider = { studioBuildSyncManifestStoreRef?.sharedLegacyBytesOnDisk() ?: 0L },
                perGridBytesProvider = { studioBuildSyncManifestStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                reclaimer = { bytesToFree ->
                    studioBuildSyncManifestStoreRef?.reclaimBytes(bytesToFree) ?: PurgeResult()
                },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_SPATIAL_PINS,
                purgePriority = 19,
                perGridBytesProvider = { spatialPinStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
            ExternalStorageContributor(
                id = AssetCacheManager.CONTRIBUTOR_PERFORMANCE_DECK,
                purgePriority = 20,
                perGridBytesProvider = { performanceDeckStoreRef?.perGridBytesOnDisk() ?: emptyMap() },
                clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
            ),
        ),
        onStreamingDirDeleted = { dir -> streamingCacheRef?.deleteStreamingDirectory(dir) },
        initialExternalLocation = effectiveInitialExternal,
    )

    /** Active per-grid cache namespace key (`<cacheRoot>/grids/<key>`). */
    val activeGridCacheKey = MutableStateFlow(caches.activeGridKey())
    private val liveBuildStudioSwatchRegistry = BuildStudioSwatchSessionRegistry()

    private val _streamingCacheGeneration = MutableStateFlow(0L)

    /**
     * Monotonic generation incremented after every streaming [androidx.media3.datasource.cache.SimpleCache]
     * reset so mounted video overlays recreate their `ExoPlayer` against the new cache instance.
     */
    val streamingCacheGeneration: StateFlow<Long> = _streamingCacheGeneration.asStateFlow()

    /** Display label of the grid whose cache namespace is currently active. */
    val activeGridDisplayLabel = MutableStateFlow(initialGrid.label)

    /** Centralized startup and live-VRAM memory budget profile scaled to JVM heap, device RAM, and VRAM budget. */
    @Volatile
    var memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forAndroidContext(
        context = app,
        vramBudgetMb = prefs.vramBudgetMb,
        deviceTier = deviceTier,
    )
        private set

    val activeExoPlayerRegistry = ActiveExoPlayerRegistry()

    /** Centralized tier-aware Media3 ExoPlayer factory with bounded buffers and trim hooks. */
    val mediaPlayerFactory: MediaPlayerFactory = MediaPlayerFactory(
        deviceTierProvider = { deviceTier },
        memoryBudgetProvider = { memoryBudgetProfile },
        registry = activeExoPlayerRegistry,
    )

    /** Serializes per-grid cache switches, clears, reconfigurations, custom-grid deletions, and world-entry cache transitions. */
    private val gridCacheMutex = Mutex()

    /**
     * Monotonic cache topology epoch incremented at the start of grid switches, cache relocations,
     * and cache clears so concurrent background sweeps abort cleanly between phases and never
     * overwrite [cacheOverview] with stale grid statistics.
     */
    val cacheTopologyEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    val cacheOverviewLock = Any()

    fun currentCacheTopologyEpoch(): Long = cacheTopologyEpoch.get()

    private fun advanceCacheTopologyEpoch(): Long = synchronized(cacheOverviewLock) {
        cacheTopologyEpoch.incrementAndGet()
    }

    fun publishCacheOverview(overview: CacheOverview) {
        synchronized(cacheOverviewLock) {
            cacheOverview.value = overview
        }
    }

    fun publishSweepCacheOverview(overview: CacheOverview, sweepEpoch: Long) {
        synchronized(cacheOverviewLock) {
            if (cacheTopologyEpoch.get() == sweepEpoch && overview.activeGridKey == caches.activeGridKey()) {
                cacheOverview.value = overview
            }
        }
    }

    /** Per-grid AndroidX WebKit profile manager isolating WebView cookies, DOM storage, and HTTP cache. */
    val webViewStorage: GridWebViewStorageManager = GridWebViewStorageManager(
        initialGridKey = initialGridCacheKey,
        maxProfiles = prefs.deviceTierDefaults.maxWebViewProfiles,
        context = app,
    ).also { webViewStorageRef = it }

    val streamingCache: StreamingCacheController = StreamingCacheController(
        context = app,
        initialRootDir = caches.rootDirectory(),
        initialStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
        initialDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
        initialStreamingEnabled = prefs.isCacheBucketEnabled(CacheBucket.STREAMING),
        initialDownloadsEnabled = prefs.isCacheBucketEnabled(CacheBucket.DOWNLOADS),
        initialMemoryCacheBytes = memoryBudgetProfile.coilMemoryCacheBytes,
        isMediaSessionActive = { parcelAudioRef?.state?.value?.isAnyStreamActive == true },
        isDiskPressureActive = caches::isDiskPressureActive,
        onExternalBytesWritten = { bytes -> backgroundCacheRef?.recordExternalBytesWritten(bytes) },
    ).also { streamingCacheRef = it }

    /** Cached HTTP GET client for general asset/tile/download traffic. */
    val cachingHttp: Http = CachingHttp(assetHttp, caches.downloads)

    /** Grid-aware map tile loader backed by [assetHttp] (`OkHttpViewerHttp`) and [caches]'s `map_tiles` disk cache. */
    val mapTileLoader: MapTileLoader = MapTileLoader(
        http = assetHttp,
        diskCacheProvider = caches::activeMapTileDiskCache,
        maxMemoryEntries = prefs.deviceTierDefaults.worldMapTileBitmapCacheEntries,
        maxMemoryBytes = memoryBudgetProfile.mapTileCacheBytes,
        maxTileDimensionPx = mapTileMaxDimensionPx(deviceTier),
        preferRgb565 = deviceTier == DeviceTier.CONSTRAINED,
    )
    val cacheOverview = MutableStateFlow(caches.initialOverview())
    val cacheOperationCoordinator = CacheOperationCoordinator(scope = scope)
    val cacheOperationState: StateFlow<CacheOperationState> = cacheOperationCoordinator.state

    /** Localized cache-operation status message shown in cache settings. */
    fun cacheOperationMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Quantity-aware variant of [cacheOperationMessage] for `<plurals>` cache messages. */
    fun cacheOperationQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)

    /** Localized login-failure message shown on the login screen. */
    private fun loginFailureMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Localized local-region start failure message. */
    private fun localRegionStartMessage(resId: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).getString(resId, *args)

    /** Quantity-aware variant of [localRegionStartMessage] for `<plurals>` local-region messages. */
    private fun localRegionStartQuantityMessage(resId: Int, quantity: Int, vararg args: Any): String = LocalizedContextProvider.wrap(app).resources.getQuantityString(resId, quantity, *args)

    /** Localized host-level label (notification titles, fallback names). */
    fun localizedHostString(resId: Int): String = LocalizedContextProvider.wrap(app).getString(resId)

    /** Localized cache-bucket name for cache-operation messages. */
    private fun cacheBucketLabel(bucket: CacheBucket): String = cacheOperationMessage(
        when (bucket) {
            CacheBucket.SOUNDS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_SOUNDS)
            CacheBucket.TEXTURES -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_TEXTURES)
            CacheBucket.MESHES_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_MESHES_ASSETS)
            CacheBucket.GLTF_ASSETS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_GLTF_ASSETS)
            CacheBucket.DOWNLOADS -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_DOWNLOADS)
            CacheBucket.STREAMING -> ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_STREAMING)
        },
    )

    val cacheTotalLimitMb = MutableStateFlow(prefs.cacheTotalLimitMb)
    val cacheAutoPurgeEnabled = MutableStateFlow(prefs.cacheAutoPurgeEnabled)
    val cacheMinFreeDiskMb = MutableStateFlow(prefs.cacheMinFreeDiskMb)

    /** Background write-behind, disk-space auto-purge, glTF caching & avatar prefetch engine. */
    val backgroundCache = BackgroundAssetCacheEngine(
        cacheManager = caches,
        scope = scope,
        maxPendingWriteBytes = memoryBudgetProfile.backgroundPendingWriteBytes,
        topologyEpochProvider = { cacheTopologyEpoch.get() },
        onOverviewChangedWithEpoch = { overview, sweepEpoch ->
            publishSweepCacheOverview(overview, sweepEpoch)
        },
    ).also { backgroundCacheRef = it }
    val backgroundCacheTelemetry = backgroundCache.telemetry
    val savedPasswordCount = MutableStateFlow(0)
    val biometricPaymentConfirmEnabled = MutableStateFlow(prefs.biometricPaymentConfirmEnabled)
    val biometricPaymentThresholdLinden = MutableStateFlow(prefs.biometricPaymentThresholdLinden)
    val biometricSavedAccountUnlockEnabled = MutableStateFlow(prefs.biometricSavedAccountUnlockEnabled)
    val systemSearchIndexingEnabled = MutableStateFlow(prefs.systemSearchIndexingEnabled)
    val autoBackupSettingsEnabled = MutableStateFlow(prefs.autoBackupSettingsEnabled)
    val gesturesEnabled = MutableStateFlow(prefs.gesturesEnabled)

    fun setAutoBackupSettingsEnabled(enabled: Boolean) {
        prefs.autoBackupSettingsEnabled = enabled
        autoBackupSettingsEnabled.value = enabled
    }

    fun setGesturesEnabled(enabled: Boolean) {
        prefs.gesturesEnabled = enabled
        gesturesEnabled.value = enabled
    }

    fun setBiometricPaymentConfirmEnabled(enabled: Boolean) {
        prefs.biometricPaymentConfirmEnabled = enabled
        biometricPaymentConfirmEnabled.value = enabled
    }

    fun setBiometricPaymentThresholdLinden(threshold: Int) {
        val clamped = BiometricGatePolicy.clampThreshold(threshold)
        prefs.biometricPaymentThresholdLinden = clamped
        biometricPaymentThresholdLinden.value = clamped
    }

    fun setBiometricSavedAccountUnlockEnabled(enabled: Boolean) {
        prefs.biometricSavedAccountUnlockEnabled = enabled
        biometricSavedAccountUnlockEnabled.value = enabled
    }

    fun setSystemSearchIndexingEnabled(enabled: Boolean) {
        prefs.systemSearchIndexingEnabled = enabled
        systemSearchIndexingEnabled.value = enabled
        if (!enabled) {
            cancelAppSearchFriendsSync(resetCache = true)
            scope.launch(Dispatchers.IO) {
                val _ = appSearchIndexManager.clearAll()
                appSearchIndexManager.close()
            }
        } else {
            scheduleAppSearchFullAccountSync()
        }
    }
    private val groupChatSilenceLock = Any()
    private val _groupChatSilence = MutableStateFlow(
        GroupChatSilenceState(persisted = prefs.loadGroupChatMuteRules()),
    )

    /** Single reactive source of truth for per-group chat mute and timed snooze rules. */
    val groupChatSilence: StateFlow<GroupChatSilenceState> = _groupChatSilence.asStateFlow()

    /** Evaluates whether [groupId] is silenced at [nowMs], lazily pruning expired timed snoozes. */
    fun isGroupMuted(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = groupSilenceRule(groupId, nowMs) != null

    /** Returns the active [GroupSilenceRule] for [groupId] at [nowMs], lazily pruning expired timed snoozes. */
    fun groupSilenceRule(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ): GroupSilenceRule? {
        val snapshot = _groupChatSilence.value
        if (!snapshot.hasExpiredPersisted(nowMs)) {
            return snapshot.activeRuleFor(groupId, nowMs)
        }
        val pruned = synchronized(groupChatSilenceLock) {
            val current = _groupChatSilence.value
            if (!current.hasExpiredPersisted(nowMs)) {
                current
            } else {
                val next = current.pruneExpired(nowMs)
                prefs.saveGroupChatMuteRules(next.persisted, nowMs = nowMs)
                _groupChatSilence.value = next
                next
            }
        }
        return pruned.activeRuleFor(groupId, nowMs)
    }

    private var companionSessionManagerRef: CompanionSessionManager? = null

    /**
     * Shared per-account filter policy resolving live companion DND/mute state, cached per-account
     * VIP friends, and grid-scoped group mutes without leaking primary account filters.
     */
    internal val companionAlertFilterPolicy = CompanionAlertFilterPolicy(
        sessionProvider = { accountScope -> companionSessionManagerRef?.sessionFor(accountScope) },
        vipFriendIdsLoader = { accountScope ->
            val profile = companionSessionManagerRef?.profileFor(accountScope)
            if (profile != null) {
                prefs.loadVipFriendIds(prefs.canonicalAccountScope(profile.gridKey, profile.residentName))
            } else {
                emptySet()
            }
        },
        gridScopeForAccount = { accountScope ->
            companionSessionManagerRef?.profileFor(accountScope)?.gridKey?.let { prefs.resolveGridScope(it) }
        },
        primaryGridScopeProvider = { prefs.resolveGridScope(activeGridCacheKey.value) },
        primaryIsGroupMuted = { groupId, nowMs -> isGroupMuted(groupId, nowMs) },
        groupMuteRulesLoader = { gridScope, nowMs ->
            prefs.loadGroupChatMuteRules(gridScope = gridScope, nowMs = nowMs)
        },
    )

    /** Standalone, project-scoped disk-backed Local Texture store persisted across sessions. */
    val studioLocalAssetStore: StudioLocalAssetStore = ViewerHostLocalTextureController.createStudioLocalAssetStore(
        filesDir = app.filesDir,
        deviceTier = deviceTier,
        localTextureCacheBytes = memoryBudgetProfile.localTextureCacheBytes,
    ).also { studioLocalAssetStoreRef = it }

    private val localTextureController = ViewerHostLocalTextureController(this)
    val localMeshController = ViewerHostLocalMeshController(this)

    val session = ViewerSession(
        capabilityHttp, scope,
        parcelMediaAutoPlayEnabled = { prefs.mediaAutoPlayEnable },
        tentativeAutoPlay = { prefs.mediaTentativeAutoPlay },
        mirrorScriptDebugToLocalChat = { prefs.scriptDebugMirrorToLocalChat },
        gesturesEnabled = { prefs.gesturesEnabled },
        defaultCreationPermissions = { defaultCreationPermissions.value },
        muteCacheStore = prefs.muteCacheStore,
        notificationStore = prefs.notificationStore,
        assetDiskCache = caches.meshesAssets,
        textureDiskCache = caches.textures,
        networkMonitor = networkMonitor,
        errorRecoveryManager = errorRecoveryManager,
        monotonicClock = SystemClock::elapsedRealtime,
        isGroupMuted = { isGroupMuted(it) },
        endpointPolicy = endpointPolicy,
        initialDisplayNameFormat = prefs.displayNameFormat,
        deviceTier = deviceTier,
        maxChatEntries = prefs.deviceTierDefaults.maxChatEntries,
        maxGroupChatPerSession = prefs.deviceTierDefaults.maxGroupChatEntriesPerSession,
        maxRetainedGroupChatSessions = prefs.deviceTierDefaults.maxRetainedGroupChatSessions,
        maxRetainedConferenceChatSessions = prefs.deviceTierDefaults.maxRetainedConferenceChatSessions,
        maxTotalGroupAndConferenceChatEntries = prefs.deviceTierDefaults.maxTotalGroupAndConferenceChatEntries,
        presenceNoticeFormatter = AndroidPresenceNoticeFormatter(app),
        eventQueueHttp = eventQueueHttp,
        initialChatOutboundOptions = ChatOutboundOptions(
            allowMuPose = prefs.chatAllowMuPose,
            autoCloseOoc = prefs.chatAutoCloseOoc,
            autoSplitLongMessages = prefs.chatAutoSplitLongMessages,
        ),
        initialTypingSettings = OutgoingTypingSettings(
            playTypingAnimation = prefs.playTypingAnimation,
            sendLocalTypingIndicators = prefs.sendLocalTypingIndicators,
            sendImTypingIndicators = prefs.sendImTypingIndicators,
        ),
        studioLocalAssets = studioLocalAssetStore,
        onBeforeInventoryReset = { snapshot ->
            val _ = persistInventorySnapshotAsync(snapshot)
        },
        onNotecardCached = { assetId ->
            val _ = recordCachedNotecardAsync(assetId)
        },
    ).apply {
        lslPreprocessorConfigProvider = { lslPreprocessorConfig.value }
        lslLocalIncludeReader = { folderUri, includeName -> lslFolders.readSafLslInclude(includeName, folderUri) }
    }

    private val _mapTileCacheTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` and cache clears so active [MapScreen] instances clear their tile bitmap cache. */
    val mapTileCacheTrimSignal: StateFlow<Long> = _mapTileCacheTrimSignal.asStateFlow()

    private val _assetCacheClearGeneration = MutableStateFlow(0L)

    /** Monotonic counter incremented on active-grid asset cache clears and texture/mesh/glTF bucket clears. */
    val assetCacheClearGeneration: StateFlow<Long> = _assetCacheClearGeneration.asStateFlow()

    private val _meshScanTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on `trimMemory` so active mesh integrity scanner panels release cached scan results. */
    val meshScanTrimSignal: StateFlow<Long> = _meshScanTrimSignal.asStateFlow()

    private val _hudLoupeTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active HUD loupe sessions release their snapshot bitmap. */
    val hudLoupeTrimSignal: StateFlow<Long> = _hudLoupeTrimSignal.asStateFlow()

    private val _cameraPassthroughTrimSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented on [trimMemory] so active CameraX 2D passthrough pauses under memory pressure. */
    val cameraPassthroughTrimSignal: StateFlow<Long> = _cameraPassthroughTrimSignal.asStateFlow()

    data class MemoryTrimEvent(
        val sequence: Long = 0L,
        val tier: MemoryTrimTier = MemoryTrimTier.NORMAL,
    )

    private val _dressingRoomTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so modal [OfflineDressingRoomSheet]
     * instances can trim GPU caches or fall back to 2D without overwriting
     * [activeRenderEngineRegistry].
     */
    val dressingRoomTrimEvent: StateFlow<MemoryTrimEvent> = _dressingRoomTrimEvent.asStateFlow()

    private val _bulkUploadTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active bulk upload queues can
     * recycle thumbnails while preserving spooled payload files on disk.
     */
    val bulkUploadTrimEvent: StateFlow<MemoryTrimEvent> = _bulkUploadTrimEvent.asStateFlow()

    private val _oxpBackupTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so idle [app.linkpoint.viewer.ui.OxpImportWizardDialog]
     * instances can evict resident `.oxp` archives from Compose state under memory pressure.
     */
    val oxpBackupTrimEvent: StateFlow<MemoryTrimEvent> = _oxpBackupTrimEvent.asStateFlow()

    private val _poserCaptureTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so active live face puppeteering and
     * Poser Studio camera capture sessions release CameraX pipelines and native ML detectors under
     * memory pressure.
     */
    val poserCaptureTrimEvent: StateFlow<MemoryTrimEvent> = _poserCaptureTrimEvent.asStateFlow()

    private val _snapshotPreviewTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open snapshot preview sheets can
     * drop before-frame bitmaps on moderate/normal trim and release idle preview bitmaps on
     * aggressive trim.
     */
    val snapshotPreviewTrimEvent: StateFlow<MemoryTrimEvent> = _snapshotPreviewTrimEvent.asStateFlow()

    private val _creativeToolTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open creative dialogs
     * ([app.linkpoint.viewer.ui.CameraTextureCaptureDialog] and
     * [app.linkpoint.viewer.ui.LocalTextureSketchpadDialog]) release expendable preview bitmaps,
     * redo stacks, and reduce reload pressure without losing active user edits.
     */
    val creativeToolTrimEvent: StateFlow<MemoryTrimEvent> = _creativeToolTrimEvent.asStateFlow()

    private val _scriptEditorTrimEvent = MutableStateFlow(MemoryTrimEvent())

    /**
     * Monotonic memory trim signal emitted on [trimMemory] so open script editors can prune
     * undo/redo history snapshots and non-active draft buffers under memory pressure.
     */
    val scriptEditorTrimEvent: StateFlow<MemoryTrimEvent> = _scriptEditorTrimEvent.asStateFlow()

    /**
     * Bounded session-scoped holder for large active script drafts so configuration changes
     * preserve unsaved script text without overflowing Android's Binder saved-instance Bundle.
     */
    val scriptEditorDrafts = ScriptEditorDraftStore()

    /** Active session spool directory protected from background stale-file sweeps. */
    @Volatile
    var activeBulkUploadSpoolDirPath: String? = null

    /** Active staged COLLADA export file protected from background stale-file sweeps. */
    @Volatile
    var activeColladaStagedExportPath: String? = null

    private val terrainTilePipeline = TerrainTileBitmapPipeline(
        regionFlow = session.region,
        terrainVersionFlow = session.terrainVersion,
        heightmap = session.heightmap,
        scope = scope,
    )

    /** Shared background-rasterized 128x128 procedural terrain tile bitmap for minimap, world map, and radar. */
    val terrainTileBitmap: StateFlow<Bitmap?> = terrainTilePipeline.terrainTileBitmap

    /** Shared appearance draft state hoisted across AppearanceEditorTab and BodyShapeStudioSheet. */
    val appearanceDraft = AppearanceDraftController(
        setSessionEditingDirty = session::setAppearanceEditingDirty,
        setSessionDirtyLayers = session::setDirtyAppearanceLayers,
        getSessionDirtyLayers = { session.dirtyAppearanceLayers.value },
        avatarAppearanceProvider = session.scene::avatarAppearance,
    )

    /** Coordinates client-only BoM compositing previews while editing wearable textures. */
    val appearanceBomPreview = AppearanceBomPreviewCoordinator(
        scope = scope,
        localTextures = session.localTextures,
        applyLocalBomOverride = ::applyLocalBomOverride,
        clearLocalBomOverride = ::clearLocalBomOverride,
        hotReloadLocalTexture = { id, width, height, rgbaBottomUp, hasAlpha ->
            hotReloadLocalTexture(
                localTextureId = id,
                width = width,
                height = height,
                rgbaBottomUp = rgbaBottomUp,
                hasAlpha = hasAlpha,
            )
        },
        removeLocalTexture = ::removeLocalTexture,
        evictLocalTextureIds = ::evictLocalTextureIds,
        wornWearablesProvider = { session.wornWearables.value },
        editorStateProvider = { appearanceDraft.state.value },
        fetchWornWearable = { type, itemId -> session.fetchWornWearable(type, itemId) },
        awaitTexture = { id, maxDim -> textures.awaitTexture(id, targetMaxDimension = maxDim) },
    )

    /** Controls the top-level slide-over Notification Center drawer across all shells and Zen mode. */
    val notificationDrawerOpen = MutableStateFlow(false)

    /** Controls the unified Places modal drawer (Favorites, Landmarks, History, Destinations). */
    val placesDrawerOpen = MutableStateFlow(false)

    /** Active tab requested when opening [PlacesDrawer]. */
    val placesDrawerTab = MutableStateFlow(PlacesTab.FAVORITES)

    /** Pending region name to search and preview on the World Map (e.g. triggered from Places History). */
    val pendingMapRegionQuery = MutableStateFlow<String?>(null)

    /** Persistent toggle controlling whether the global Favorites bar is shown below the top header. */
    val showFavoritesBar = MutableStateFlow(prefs.showFavoritesBar)

    /** Persistent toggle controlling whether `CHAT_TYPE_DEBUG_MSG` messages also mirror into local chat. */
    val scriptDebugMirrorToLocalChat = MutableStateFlow(prefs.scriptDebugMirrorToLocalChat)

    /** Persistent toggle controlling whether closing the Script Debug console clears stored entries. */
    val scriptDebugClearOnClose = MutableStateFlow(prefs.scriptDebugClearOnClose)

    fun openNotificationDrawer() {
        notificationDrawerOpen.value = true
        backgroundNotifications.clearWorldAlerts()
    }

    fun closeNotificationDrawer() {
        closeNotificationDrawerIfOpen(notificationDrawerOpen, session::markAllNotificationsRead)
    }

    fun openPlacesDrawer(initialTab: PlacesTab = PlacesTab.FAVORITES) {
        placesDrawerTab.value = initialTab
        placesDrawerOpen.value = true
        session.loadPlacesFolders()
    }

    fun closePlacesDrawer() {
        placesDrawerOpen.value = false
    }

    fun setShowFavoritesBar(enabled: Boolean) {
        prefs.showFavoritesBar = enabled
        showFavoritesBar.value = enabled
        if (enabled) {
            session.loadPlacesFolders()
        }
    }

    fun setScriptDebugMirrorToLocalChat(enabled: Boolean) {
        prefs.scriptDebugMirrorToLocalChat = enabled
        scriptDebugMirrorToLocalChat.value = enabled
    }

    fun setScriptDebugClearOnClose(enabled: Boolean) {
        prefs.scriptDebugClearOnClose = enabled
        scriptDebugClearOnClose.value = enabled
    }

    fun previewRegionOnMap(regionName: String) {
        val clean = regionName.trim()
        if (clean.isEmpty()) return
        placesDrawerOpen.value = false
        pendingMapRegionQuery.value = clean
    }

    fun consumePendingMapRegionQuery(): String? {
        val current = pendingMapRegionQuery.value
        if (current != null) {
            pendingMapRegionQuery.value = null
        }
        return current
    }
    val textureMemoryTier: TextureMemoryTier
        get() = TextureMemoryTier.fromDeviceTier(deviceTier)
    val assetStreamingTier: AssetStreamingTier
        get() = AssetStreamingTier.fromDeviceTier(deviceTier)
    val textures = TextureFetcher.forMemoryTier(
        tier = textureMemoryTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveTextureCapability(session.capabilities.value) },
        maxDimension = prefs.maxTextureDimension,
        diskCache = caches.textures,
        maxDecodedCacheBytes = minOf(
            memoryBudgetProfile.textureDecodedCacheBytes,
            textureMemoryTier.maxDecodedCacheBytes,
        ),
        maxMipCacheBytes = minOf(
            memoryBudgetProfile.textureMipCacheBytes,
            textureMemoryTier.maxMipCacheBytes,
        ),
        generateCpuMipChain = false,
        maxStagedRawBytes = memoryBudgetProfile.textureStagedRawBytes,
        localTextureResolver = ::resolveLocalTextureData,
    )
    val sculpts = SculptFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveTextureCapability(session.capabilities.value) },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.sculptCacheBytes,
    )
    val meshes = MeshFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { resolveMeshCapability(session.capabilities.value) },
        diskCache = caches.meshesAssets,
        maxRawCacheBytes = memoryBudgetProfile.meshRawCacheBytes,
        maxDecodedEntries = memoryBudgetProfile.meshDecodedCacheEntries,
        maxDecodedCacheBytes = memoryBudgetProfile.meshDecodedCacheBytes,
        localMeshResolver = session.localMeshes::resolveDecodedMesh,
    )

    /** PBR glTF 2.0 material assets (design §6, step 3b): cached in dedicated glTF disk bucket. */
    val materials = MaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        diskCache = caches.gltfAssets,
        maxCachedBytes = memoryBudgetProfile.materialCacheBytes,
        localMaterialResolver = session.localTextures::resolvePbrMaterial,
    )

    /** Legacy Blinn-Phong material alpha modes & cutoffs fetched from the RenderMaterials capability. */
    val legacyMaterials = LegacyMaterialFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = capabilityHttp,
        scope = scope,
        capability = { session.capabilities.value["RenderMaterials"] },
        maxEntries = memoryBudgetProfile.legacyMaterialCacheEntries,
    )

    /** Avatar & Animesh `.anim` keyframe animations fetched via ViewerAsset. */
    val animations = AnimFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        diskCache = caches.meshesAssets,
        maxCachedBytes = memoryBudgetProfile.animCacheBytes,
    )

    /** Sound assets come from the region's ViewerAsset capability, backed by persistent disk cache. */
    val sounds = SoundFetcher.forStreamingTier(
        tier = assetStreamingTier,
        http = assetHttp,
        scope = scope,
        capability = { session.capabilities.value["ViewerAsset"] },
        maxCacheBytes = memoryBudgetProfile.soundRawCacheBytes,
        diskCache = caches.sounds,
    )

    /** Persist and apply WebRTC voice audio processing settings (AEC, AGC, 5-level NS). */
    fun updateVoiceProcessingSettings(settings: VoiceProcessingSettings) {
        prefs.saveVoiceProcessingSettings(settings)
        session.updateVoiceProcessingSettings(settings)
    }

    /** Shared Android OS audio policy gate (audio mode, ringer mode, DND, sound effects). */
    val systemAudioPolicyGate = SystemAudioPolicyGate(app)

    /** Centralized Android audio focus arbitration across voice, ringtone, previews, UI chimes, and parcel media. */
    val audioFocusCoordinator = AppAudioFocusCoordinator(app)

    /** Shared Android 13+ head-tracking hub feeding both 3D binaural SFX and WebRTC spatial voice. */
    val headTrackingHub = HeadTrackingHub(app)

    /** Live status of the shared Android 13+ head-tracking hub. */
    val headTrackingStatus: StateFlow<HeadTrackingStatus>
        get() = headTrackingHub.status

    /** Native Android WebRTC voice engine wired into `session.voice.engine`. */
    val voiceEngine = AndroidWebRtcVoiceEngine(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        onAudioModeChanged = { systemAudioPolicyGate.warmUpAsync() },
        defaultHandheldSpeaker = prefs.voiceHandheldSpeakerDefault,
    )

    /** Shared hardware Push-to-Talk key state machine used by both foreground window keys and background Media3 sessions. */
    val hardwarePttKeyRouter = HardwarePttKeyRouter()

    private val backgroundHeadsetPttStandbyActive = MutableStateFlow(false)

    /** Jetpack Core-Telecom coordinator for incoming/outgoing calls, spatial voice, hold/resume, and endpoints. */
    val voiceTelecomCoordinator = VoiceTelecomCoordinator(
        context = app,
        scope = scope,
        onTelecomAnswerIncoming = { callId ->
            acceptIncomingVoiceCall(callId, fromTelecomAnswer = true)
        },
        onTelecomRejectIncoming = { callId ->
            rejectIncomingVoiceCall(callId)
        },
        onTelecomHangUp = {
            hangUpVoiceCall()
        },
        onTelecomMuteChanged = { muted ->
            if (session.voice.microphoneMuted.value != muted) {
                session.voice.setMicrophoneMuted(muted)
            }
        },
        onTelecomHoldChanged = { held ->
            voiceEngine.onTelecomHoldChanged(held)
        },
        onTelecomOwnershipChanged = { owned ->
            voiceEngine.setTelecomManaged(owned)
        },
        onTelecomRoutingChanged = { availableRoutes, activeRoute ->
            voiceEngine.updateTelecomRoutingState(availableRoutes, activeRoute)
        },
        shouldSuppressSpatialTelecomForHeadsetPtt = ::isSpatialHeadsetHookPttActive,
        privacyPolicyProvider = ::currentNotificationPrivacyPolicy,
    )

    /** Opt-in API 33+ on-device live captions and transcript controller for incoming WebRTC voice. */
    val voiceLiveCaptions: VoiceLiveCaptionController = createVoiceLiveCaptionController()

    /** Shared coordinator tracking busy state and inline failure feedback for all voice UI controls. */
    val voiceActionCoordinator = VoiceActionCoordinator()

    /** Live available and active voice communication audio routes. */
    val voiceAudioRoutingState: StateFlow<VoiceAudioRoutingState>
        get() = voiceEngine.audioRoutingState

    /** Unified hardware keyboard (SL defaults) + game controller input controller. */
    val worldInput = WorldInputController(
        initialConfig = InputConfig.parse(prefs.inputConfigRaw),
        expiryScope = scope,
    )
    val audioSettings = MutableStateFlow(AudioSettings.load(prefs))

    /** Places object sounds in 3D around the camera or avatar. */
    val soundController = SoundController(
        context = app,
        session = session,
        sounds = sounds,
        scope = scope,
        settings = audioSettings,
        soundStageDir = File(caches.rootDirectory(), "sound_stage"),
        powerProfile = session.powerProfile,
        maxPcmCacheBytes = memoryBudgetProfile.soundPcmCacheBytes,
        headTrackingHub = headTrackingHub,
        voiceAudioRoutingState = voiceEngine.audioRoutingState,
        blacklistedSoundIds = { assetBlacklistStoreRef?.state?.value?.soundIds ?: emptySet() },
        quarantinedObjectAndOwnerIds = { assetBlacklistStoreRef?.state?.value?.objectAndAvatarIds ?: emptySet() },
        muteNonHud3dSounds = { griefPanicShieldControllerRef?.state?.value?.effectiveMuteNonHud3dSounds == true },
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
        weatherSettings = { weatherSettings.value },
        maxBinauralSources = prefs.deviceTierDefaults.maxBinauralAudioSources,
        resolveVoiceSpeakerName = { id -> session.knownName(id) },
        voiceRadarCaptionsProvider = {
            val captionState = voiceLiveCaptions.state.value
            if (!captionState.supported || !captionState.enabled || !captionState.layoutMode.showsEdgePills) {
                emptyMap()
            } else {
                val nowMs = System.currentTimeMillis()
                captionState.activeSpeakerCaptions(nowMs = nowMs).mapValues { (_, segment) ->
                    SoundRadarVoiceCaption(
                        text = segment.formattedCaptionText(
                            translationEnabled = captionState.translationEnabled,
                            displayMode = captionState.displayMode,
                            compact = true,
                        ),
                        timestampMs = segment.timestampMs,
                        isFinal = segment.isFinal,
                        speakerName = segment.speakerName,
                    )
                }
            }
        },
        allowVoiceRadarNamesProvider = {
            val rlvaAllowsNames = !(rlvaEnabled.value && !session.rlva.canShowNames())
            rlvaAllowsNames && !privacyShieldState.value.isActive
        },
        allowVoiceRadarCaptionsProvider = {
            val rlvaCanReceiveChat = !rlvaEnabled.value || session.rlva.canReceiveChat()
            rlvaCanReceiveChat && !privacyShieldState.value.isActive
        },
    ).also { soundControllerRef = it }

    /** Non-blocking in-process 44.1 kHz stereo PCM tap provider for Phototools video recording. */
    val worldAudioPcmTapProvider: VideoAudioPcmTapProvider = VideoAudioPcmTapProvider {
        soundController.openWorldAudioPcmTap()
    }

    private val parcelAudioHideLocation = MutableStateFlow(prefs.privacyShieldManualEnabled)
    private val parcelAudioAutoReconnectActive = MutableStateFlow(false)

    /** Per-account partitioned store for heard parcel/radio track history. */
    val trackJournalStore = TrackJournalStore(
        TrackJournalStore.defaultRootDir(app),
    ).also { trackJournalStoreRef = it }

    /** Per-account media domain filter store for parcel audio and Shared Media privacy gating. */
    val mediaDomainFilterStore = MediaDomainFilterStore()

    /** Reactive media domain filter snapshot observed by SoundScreen, SharedMediaSheet, and Root. */
    val mediaDomainFilter: StateFlow<MediaFilterSnapshot> = mediaDomainFilterStore.state

    /** Google Cast / Media3 CastPlayer coordinator for parcel streams and video overlays. */
    val castCoordinator = CastSessionCoordinator(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
    )

    /** The parcel's music stream and audio-only media (Jetpack Media3). */
    val parcelAudio = ParcelAudioPlayer(
        context = app,
        session = session,
        prefs = prefs,
        scope = scope,
        settings = audioSettings,
        cacheController = streamingCache,
        audioFocusCoordinator = audioFocusCoordinator,
        dataSaverActive = cellularDataSaverActive,
        mediaPlayerFactory = mediaPlayerFactory,
        hideLocation = parcelAudioHideLocation,
        trackJournalStore = trackJournalStore,
        autoReconnectActive = parcelAudioAutoReconnectActive,
        musicBeatProcessor = danceDeckController.parcelAudioBeatProcessor,
        onMusicPlaybackInactive = danceDeckController::onMusicPlaybackInactive,
        headsetPttStandbyActive = backgroundHeadsetPttStandbyActive,
        onMediaButtonEvent = ::dispatchBackgroundHeadsetPttMediaButton,
        mediaDomainFilter = mediaDomainFilterStore,
        castCoordinator = castCoordinator,
    ).also { parcelAudioRef = it }

    /** Local procedural UI & viewer feedback sounds (IM, chat, teleport, shutter). */
    val uiSounds = LocalUiSounds(
        context = app,
        scope = scope,
        settings = audioSettings,
        cacheDir = File(app.cacheDir, "ui_sounds"),
        isAppInForeground = { uiAudioSurfaceActive.value },
        isVoiceActive = ::isVoiceOrRingingActive,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        notificationToneProvider = { channel -> notificationToneUris.value[channel] },
    ).also { uiSoundsRef = it }

    /** Category-routed sound policy enforcing category mutes, DND, muted senders, and cooldowns. */
    val uiSoundPolicy = UiSoundPolicy()

    /** Plays [effect] if allowed by [uiSoundPolicy] for the current audio settings and session state. */
    fun playUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
    ) {
        dispatchUiSound(
            effect = effect,
            senderId = senderId,
            respectDoNotDisturb = respectDoNotDisturb,
            bypassSystemDnd = bypassSystemDnd,
            channel = channel,
            cooldownBucket = cooldownBucket,
            allowWhenBubbleOnly = allowWhenBubbleOnly,
            accountScope = accountScope,
            play = { resolvedEffect, resolvedChannel, resolvedBucket, bypassDnd ->
                uiSounds.play(
                    effect = resolvedEffect,
                    channel = resolvedChannel,
                    cooldownBucket = resolvedBucket,
                    bypassDnd = bypassDnd,
                )
            },
        )
    }

    /**
     * Dispatches a pack-aware UI interaction audio cue using the active layout pack's
     * [app.linkpoint.viewer.theme.NavChrome], respecting [AudioSettings.effectiveUiInteractionVolume],
     * [LocalUiSounds] rate limits, and [UiAudioPolicyCoordinator] gates.
     */
    fun playUiInteractionSound(
        sound: UiInteractionSound,
        userInitiated: Boolean = false,
    ) {
        uiSounds.playInteraction(
            sound = sound,
            navChrome = ViewerHostBridge.resolveLayoutPackNavChrome(layout.value),
            userInitiated = userInitiated,
        )
    }

    fun dispatchUiSound(
        effect: UiSoundEffect,
        senderId: UUID? = null,
        respectDoNotDisturb: Boolean = true,
        bypassSystemDnd: Boolean = false,
        channel: BackgroundNotificationChannel? = null,
        cooldownBucket: UiSoundCooldownBucket = UiSoundCooldownBucket.defaultFor(effect),
        allowWhenBubbleOnly: Boolean = false,
        accountScope: String? = null,
        play: (UiSoundEffect, BackgroundNotificationChannel?, UiSoundCooldownBucket, Boolean) -> Boolean,
    ) {
        if (!allowWhenBubbleOnly && !appInForeground.value) {
            return
        }
        val effectiveChannel = channel ?: LocalUiSounds.notificationChannelFor(effect)
        if (effectiveChannel != null && Prefs.isSilentNotificationTone(notificationToneUris.value[effectiveChannel])) {
            return
        }
        val effectiveDoNotDisturb = if (accountScope != null) {
            companionAlertFilterPolicy.isDoNotDisturb(accountScope)
        } else {
            session.doNotDisturb.value
        }
        val effectiveMutedIds = if (accountScope != null) {
            companionAlertFilterPolicy.mutedIds(accountScope)
        } else {
            session.mutedIds.value
        }
        if (uiSoundPolicy.canPlay(
                effect = effect,
                settings = audioSettings.value,
                doNotDisturb = effectiveDoNotDisturb,
                respectDoNotDisturb = respectDoNotDisturb,
                senderId = senderId,
                mutedIds = effectiveMutedIds,
                cooldownBucket = cooldownBucket,
            )
        ) {
            val played = play(effect, channel, cooldownBucket, bypassSystemDnd)
            if (played) {
                uiSoundPolicy.recordPlayed(cooldownBucket)
            }
        }
    }

    /** Plays the foreground chime for a firing scheduled event reminder via [LocalUiSounds]. */
    fun playEventReminderForegroundChime() {
        playUiSound(
            effect = UiSoundEffect.ALERT,
            respectDoNotDisturb = true,
            channel = BackgroundNotificationChannel.EVENT_REMINDERS,
            cooldownBucket = UiSoundCooldownBucket.EVENT_REMINDER,
        )
    }

    /** Local MCP Server governance, approval queue, audit trail, and Kill Switch. */
    val mcpPolicy = McpPolicyController(approvalTimeoutMs = prefs.mcpApprovalTimeoutMs).apply {
        applyPersistedPermissions(prefs.loadMcpToolPermissions())
    }

    /** Centralized unified Privacy Shield state (manual toggle + automatic recording protection). */
    private val privacyShieldController = PrivacyShieldController(
        initialManualEnabled = prefs.privacyShieldManualEnabled,
        persistManualEnabled = { enabled -> prefs.privacyShieldManualEnabled = enabled },
        onStateChanged = { requestQuickSettingsTilesRefresh(app) },
    )

    val privacyShieldState: StateFlow<PrivacyShieldState> = privacyShieldController.state

    /** Persistent Pocket 3D-Off mode: unmounts 3D viewport, pauses scene downloads, and lowers simulator throttle. */
    private val _pocketModeEnabled = MutableStateFlow(prefs.pocketModeEnabled)
    val pocketModeEnabled: StateFlow<Boolean> = _pocketModeEnabled.asStateFlow()

    /** Strictly in-memory one-tap Grief Panic Shield controller (never persisted to Prefs). */
    private val griefPanicShieldController = GriefPanicShieldController().also {
        griefPanicShieldControllerRef = it
    }

    val griefPanicShieldState: StateFlow<GriefPanicShieldState> = griefPanicShieldController.state

    /** Strictly in-memory Safe Arrival override controller (never persisted to Prefs). */
    private val safeArrivalOverrideController = SafeArrivalOverrideController(
        onStateChanged = { state ->
            val effectiveDraw = state.effectiveDrawDistanceMeters(drawDistanceMeters.value)
            session.updateDrawDistance(effectiveDraw)
            currentActiveWorldRenderEngine()?.let { engine ->
                engine.setSafeArrivalOverrideActive(state.active)
                engine.drawDistanceMeters = effectiveDraw
            }
        },
    )

    val safeArrivalOverrideState: StateFlow<SafeArrivalOverrideState> = safeArrivalOverrideController.state

    /** Commute spoken readout coordinator with priority queueing, audio focus, and locale routing. */
    val spokenReadout = SpokenReadoutCoordinator(
        engine = AndroidSpokenReadoutTtsEngine(appContext = app, scope = scope),
        audioFocusCoordinator = audioFocusCoordinator,
        settingsProvider = { audioSettings.value },
        policyGate = systemAudioPolicyGate,
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
        isDoNotDisturb = { session.doNotDisturb.value },
        mutedIdsProvider = { session.mutedIds.value },
        isDoNotDisturbForAccount = { companionAlertFilterPolicy.isDoNotDisturb(it) },
        mutedIdsForAccount = { companionAlertFilterPolicy.mutedIds(it) },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        isHeadsetConnected = {
            AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)
        },
        translationStatesProvider = { chatTranslationControllerRef?.messageStates?.value ?: emptyMap() },
        detectedLanguagesProvider = { chatTranslationControllerRef?.conversationDetectedLanguages?.value ?: emptyMap() },
        radarStringsProvider = { RadarAlertStrings.fromContext(LocalizedContextProvider.wrap(app)) },
        dialogStringsProvider = { SpokenReadoutDialogStrings.fromContext(LocalizedContextProvider.wrap(app)) },
        redactedSpokenStringsProvider = { PrivacyShieldRedactedSpokenStrings.fromContext(app) },
        canShowRadarNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        canShowRadarLocation = { !rlvaEnabled.value || session.rlva.canShowLocation() },
    )

    /** Centralized pure-Kotlin foreground sound router for live session flows and presented alerts. */
    val foregroundAlertRouter = ForegroundAlertRouter(
        scope = scope,
        chat = session.chat,
        groupChat = session.groupChat,
        conferenceChat = session.conferenceChat,
        offers = session.offers,
        dialogs = session.dialogs,
        scriptPermissions = session.scriptPermissions,
        paymentNotices = session.paymentNotices,
        groupNotices = session.groupNotices,
        playSound = { effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
            playUiSound(
                effect = effect,
                senderId = senderId,
                respectDoNotDisturb = respectDoNotDisturb,
                bypassSystemDnd = bypassSystemDnd,
                channel = channel?.toNotificationChannel(),
                cooldownBucket = cooldownBucket,
                allowWhenBubbleOnly = true,
            )
        },
        radarPresenceEvents = session.radarPresenceEvents,
        shouldPlayRadarPresenceSound = { event ->
            radarAlertSound.value && !RadarAlertFormatter.shouldSuppress(
                event = event,
                mutedIds = session.mutedIds.value,
                chatRangeEnabled = radarAlertChatRange.value,
                drawDistanceEnabled = radarAlertDrawDistance.value,
                regionEnabled = radarAlertRegion.value,
            )
        },
        keywordMatcherProvider = ::currentKeywordMatcher,
        scriptTeleportRequests = session.scriptTeleportRequests,
        isGroupMuted = { isGroupMuted(it) },
        mcpPendingApprovals = mcpPolicy.pendingApprovals,
        isMcpApprovalsEnabled = { notifyMcpApprovals.value },
        isInPictureInPictureMode = { isInPictureInPictureMode.value },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        experiencePermissions = session.experiencePermissions,
        onSpokenAlert = spokenReadout::onAlertEvent,
        shouldSpeakRadarPresence = { event ->
            !RadarAlertFormatter.shouldSuppress(
                event = event,
                mutedIds = session.mutedIds.value,
                chatRangeEnabled = radarAlertChatRange.value,
                drawDistanceEnabled = radarAlertDrawDistance.value,
                regionEnabled = radarAlertRegion.value,
            )
        },
        isAppInForeground = { appInForeground.value },
        isConversationOpenInBubble = { backgroundNotifications.isConversationOpenInBubble(it) },
        isVipFriend = { it in vipFriendIds.value },
        playCompanionSound = { accountScope, effect, senderId, respectDoNotDisturb, bypassSystemDnd, channel, cooldownBucket ->
            playUiSound(
                effect = effect,
                senderId = senderId,
                respectDoNotDisturb = respectDoNotDisturb,
                bypassSystemDnd = bypassSystemDnd,
                channel = channel?.toNotificationChannel(),
                cooldownBucket = cooldownBucket,
                allowWhenBubbleOnly = true,
                accountScope = accountScope,
            )
        },
        companionFilterPolicy = companionAlertFilterPolicy,
    )

    /** Coordinates live simulator alert toasts, modal alert dialogs, and queued `LoadURL` modals. */
    val notificationPresentation = NotificationPresentationCoordinator(
        scope = scope,
        isDoNotDisturb = { session.doNotDisturb.value },
        onPlayAlertSound = { record -> foregroundAlertRouter.onNotificationPresented(record) },
        onMarkNotificationRead = { session.markNotificationRead(it) },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        redactToast = { record ->
            val localized = LocalizedContextProvider.wrap(app)
            PrivacyShieldPolicy.redactNotificationToast(
                record = record,
                redactedTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_TITLE)),
                redactedBody = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.PRIVACY_SHIELD_REDACTED_NOTIFICATION_BODY)),
            )
        },
    )

    /** Active floating non-modal simulator alert toasts (capped at 2). */
    val activeAlertToasts = notificationPresentation.activeAlertToasts

    /** Queued modal simulator alerts (`modal = true` or `ImDialog.MESSAGE_BOX`). */
    val pendingModalAlerts = notificationPresentation.pendingModalAlerts

    /** Currently presented modal simulator alert awaiting explicit `OK` acknowledgment. */
    val activeModalAlert = notificationPresentation.activeModalAlert

    /** Pending `LoadURL` / `IM_GOTO_URL` notification awaiting user host confirmation in `LoadUrlCautionModal`. */
    val pendingWebLinkModal = notificationPresentation.pendingWebLinkModal

    fun dismissAlertToast(id: String, markRead: Boolean = true) {
        notificationPresentation.dismissAlertToast(id, markRead = markRead)
    }

    fun acknowledgeModalAlert(id: String) {
        notificationPresentation.acknowledgeModalAlert(id)
    }

    fun openWebLinkCaution(record: app.linkpoint.core.model.NotificationRecord) {
        notificationPresentation.openWebLinkCaution(record)
    }

    fun openWebLinkCaution(url: String, senderName: String? = null, body: String = "") {
        val validation = LoadUrlValidator.validate(url)
        val resolvedUrl = (validation as? LoadUrlValidationResult.Valid)?.url ?: url.trim()
        val resolvedHost = (validation as? LoadUrlValidationResult.Valid)?.host
        val cleanSender = senderName?.trim().orEmpty()
        openWebLinkCaution(
            NotificationRecord(
                id = "chat_link_${System.nanoTime()}",
                category = NotificationCategory.LINKS,
                kind = NotificationKind.WEB_LINK,
                title = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIFICATION_WEB_LINK_IN_CHAT)),
                subtitle = cleanSender,
                body = body,
                timestampMs = System.currentTimeMillis(),
                status = NotificationStatus.READ,
                requiresCaution = true,
                url = resolvedUrl,
                host = resolvedHost,
                senderName = cleanSender.takeIf { it.isNotEmpty() },
            ),
        )
    }

    fun dismissWebLinkCaution(markRead: Boolean = true) {
        notificationPresentation.dismissWebLinkCaution(markRead = markRead)
    }
    val loginUi = MutableStateFlow<LoginUi>(LoginUi.Idle)

    /** Testable Jetpack Credential Manager gateway; overridable in JVM/Robolectric tests. */
    @Volatile
    var credentialGateway: LoginCredentialGateway = credentialGatewayOverride ?: AndroidLoginCredentialGateway()

    @Volatile
    var credentialAutoPromptAttemptedThisSession: Boolean = false
        private set

    @Volatile
    var credentialPromptDismissedThisSession: Boolean = false
        private set

    fun markCredentialAutoPromptAttempted() {
        credentialAutoPromptAttemptedThisSession = true
    }

    fun markCredentialPromptDismissed() {
        credentialAutoPromptAttemptedThisSession = true
        credentialPromptDismissedThisSession = true
    }

    private val _pendingCredentialSave = MutableStateFlow<PendingCredentialSave?>(null)

    /** One-shot request emitted after a successful remote login with a manually entered/edited password. */
    val pendingCredentialSave: StateFlow<PendingCredentialSave?> = _pendingCredentialSave.asStateFlow()

    fun consumePendingCredentialSave(id: String? = null) {
        if (id == null || _pendingCredentialSave.value?.id == id) {
            _pendingCredentialSave.value = null
        }
    }

    /**
     * In-memory login credential draft preserved across Activity recreation (e.g. locale changes).
     * Never persisted to `savedInstanceState` bundles or `Prefs`.
     */
    @Volatile
    private var loginFormDraft: LoginFormDraft? = null

    fun currentLoginFormDraft(accountKey: String): LoginFormDraft? = loginFormDraft?.takeIf { it.matchesAccount(accountKey) }

    fun updateLoginFormDraft(
        accountKey: String,
        password: String,
        passwordVisible: Boolean,
        passwordEditedManually: Boolean,
        unlockedAccountKey: String?,
    ) {
        val draft = LoginFormDraft(
            accountKey = accountKey,
            password = password,
            passwordVisible = passwordVisible,
            passwordEditedManually = passwordEditedManually,
            unlockedAccountKey = unlockedAccountKey,
        )
        loginFormDraft = draft.takeIf { it.hasRestorableState() }
    }

    fun clearLoginFormDraft() {
        loginFormDraft = null
    }

    /** Last unexpected disconnect reason preserved across the transition back to LoginScreen. */
    val lastDisconnectNotice = MutableStateFlow<DisconnectNotice?>(null)

    /** True when an unexpected disconnect notice is active and live session chat remains in memory. */
    val hasRetainedDisconnectChat: kotlinx.coroutines.flow.StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(
            lastDisconnectNotice,
            session.chat,
            session.groupChat,
            session.conferenceChat,
        ) { notice, chat, groupChat, conferenceChat ->
            notice != null && hasRetainedLiveChat(chat, groupChat, conferenceChat)
        }.stateIn(scope, SharingStarted.Eagerly, false)

    @Volatile private var loginJob: kotlinx.coroutines.Job? = null

    @Volatile
    var logoutJob: kotlinx.coroutines.Job? = null

    @Volatile private var lastKnownRegionName: String? = null

    @Volatile private var activeSessionGridKey: String = prefs.gridKey

    @Volatile private var activeSessionResidentName: String = prefs.rememberedName

    /** Monotonic revision bumped whenever per-account cached favorites are updated or cleared. */
    val cachedFavoritesRevision = MutableStateFlow(0L)

    @Volatile private var userInitiatedLogout: Boolean = false

    /** Grid key whose critical login message has actually been shown to the user this session. */
    @Volatile private var criticalMessageSeenGridKey: String? = null
    val customGrids = MutableStateFlow(prefs.loadCustomGrids())

    /**
     * Active Linkpoint Worlds (Track B) session, beside the Linden [session].
     * Exactly one is active at a time. Worlds identity/cache stay segregated
     * from SL credentials/cache; entering a world reads no SL state.
     */
    val worldSession = MutableStateFlow<WorldSession?>(null)

    @Volatile
    private var activeWorldGrid: Grid? = null

    private val worldTransitionEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    /** Enter an offline manifold world destination. No password, MFA or ToS — that is SL-only. */
    fun enterWorld(grid: Grid, displayName: String) {
        require(grid.kind == DestinationKind.LINKPOINT_WORLD) { "not a world destination" }
        val disconnectJob = abortInFlightLindenLoginAndConnection(markUserInitiatedLogout = true)
        val transitionEpoch = worldTransitionEpoch.incrementAndGet()
        retainedGrid = null
        outboundChatQueue.clear()
        clearSessionNotifications()
        session.clearRetainedChat()
        clearSessionTransientState(userInitiated = false)
        activeWorldGrid = grid
        prefs.gridKey = grid.key
        refreshActiveGrid()
        worldSession.value = LocalWorldSession(
            params = PlanetParams(seed = grid.worldSeed, name = grid.label.substringBefore(" (")),
            displayName = displayName.trim().ifEmpty {
                localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_TRAVELLER_FALLBACK_NAME))
            },
        )
        trackGridCacheJob(
            scope.launch(Dispatchers.IO) {
                disconnectJob?.join()
                switchActiveGridCache(grid, updateLindenSession = false) {
                    worldTransitionEpoch.get() == transitionEpoch && activeWorldGrid == grid
                }
            },
        )
    }

    fun leaveWorld() {
        val _ = worldTransitionEpoch.incrementAndGet()
        worldSession.value?.leave()
        worldSession.value = null
        activeWorldGrid = null
        syncActiveGridSelection()
    }
    val savedAccounts = MutableStateFlow(prefs.loadSavedAccounts())
    val contacts = MutableStateFlow(prefs.loadContacts())
    val lastSyncedMaturityRating = MutableStateFlow(prefs.loadLastSyncedMaturityRating())
    val movementControlStyle = MutableStateFlow(prefs.movementControlStyle)
    val joystickHorizontalMode = MutableStateFlow(prefs.joystickHorizontalMode)
    val thumbstickPlacement = MutableStateFlow(prefs.thumbstickPlacement)
    val doubleTapLandAction = MutableStateFlow(prefs.doubleTapLandAction)
    val hudOverlayLayoutSettings = MutableStateFlow(prefs.hudOverlayLayoutSettings)
    val navigationLayoutSettings = MutableStateFlow(prefs.navigationLayoutSettings)
    private val _hudClusterVisibility = MutableStateFlow(prefs.hudClusterVisibilitySettings)
    val hudClusterVisibility: StateFlow<HudClusterVisibilitySettings> = _hudClusterVisibility.asStateFlow()
    private val _desktopCameraHudVisible = MutableStateFlow(prefs.hudShowDesktopCameraHud)
    val desktopCameraHudVisible: StateFlow<Boolean> = _desktopCameraHudVisible.asStateFlow()
    val multiHudState = MultiHudState().apply {
        val initial = hudOverlayLayoutSettings.value
        val _ = setGlobalLayout(
            globalScale = initial.globalScale,
            paddingH = initial.horizontalPadding,
            paddingTop = initial.topPadding,
            paddingBottom = initial.bottomPadding,
        )
    }
    private val multiHudPersistence = MultiHudPersistenceController(
        multiHudState = multiHudState,
        loadPersisted = { avatarId, gridScope -> prefs.loadMultiHudState(avatarId, gridScope) },
        savePersisted = { avatarId, entries, gridScope -> prefs.saveMultiHudState(avatarId, entries, gridScope) },
        scope = scope,
        loadMacros = { avatarId, gridScope -> prefs.loadHudTapMacros(avatarId, gridScope) },
        saveMacros = { avatarId, macros, gridScope -> prefs.saveHudTapMacros(avatarId, macros, gridScope) },
    )
    private val _hudTapMacros = MutableStateFlow<List<HudTapMacro>>(emptyList())
    val hudTapMacros: StateFlow<List<HudTapMacro>> = _hudTapMacros.asStateFlow()
    private val _hudMacroStripVisible = MutableStateFlow(prefs.hudMacroStripVisible)
    val hudMacroStripVisible: StateFlow<Boolean> = _hudMacroStripVisible.asStateFlow()
    val chatLogsEnabled = MutableStateFlow(prefs.chatLogsEnabled)
    val serverDmHistorySyncEnabled = MutableStateFlow(prefs.serverDmHistorySyncEnabled).also {
        session.setServerDmSyncEnabled(it.value)
    }
    val chatTranslationFollowsAppLanguage = MutableStateFlow(prefs.isChatTranslationFollowingAppLanguage)
    val chatTranslationTargetLanguage = MutableStateFlow(prefs.chatTranslationTargetLanguage)
    val chatTranslationLocalAuto = MutableStateFlow(prefs.chatTranslationLocalAuto)
    val chatTranslationAutoThreadIds = MutableStateFlow(prefs.chatTranslationAutoThreadIds)
    val chatTranslationWifiOnly = MutableStateFlow(prefs.chatTranslationWifiOnly)
    private val chatTranslationErrorMessage: (ChatTranslationError) -> String = { error ->
        LocalizedContextProvider.wrap(app).getString(
            when (error) {
                ChatTranslationError.TRANSLATION_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_TRANSLATION_FAILED)

                ChatTranslationError.LANGUAGE_DETECTION_UNAVAILABLE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_LANGUAGE_DETECTION_UNAVAILABLE)

                ChatTranslationError.DOWNLOAD_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DOWNLOAD_FAILED)

                ChatTranslationError.DELETE_FAILED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_DELETE_FAILED)

                ChatTranslationError.INSUFFICIENT_STORAGE ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE)

                ChatTranslationError.INSUFFICIENT_STORAGE_DOWNLOAD ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_INSUFFICIENT_STORAGE_DOWNLOAD)

                ChatTranslationError.OFFLINE_PACK_REQUIRED ->
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_CHAT_TRANSLATION_ERROR_OFFLINE_PACK_REQUIRED)
            },
        )
    }
    private val translationModelGovernance = TranslationModelGovernance(
        targetLanguageProvider = { chatTranslationTargetLanguage.value },
        maxModelsProvider = { prefs.deviceTierDefaults.maxTranslationModels },
        freeDiskBytesProvider = { queryFreeDiskBytesFor(app.filesDir) },
        minFreeDiskBytesProvider = {
            maxOf(
                caches.diskSpacePolicy().minFreeDiskBytes,
                prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            )
        },
        lruStore = SharedPreferencesTranslationModelLruStore.fromContext(app),
        modelDirectoriesProvider = { TranslationModelGovernance.defaultModelDirectories(app) },
    )
    val chatTranslationController = ChatTranslationController(
        engine = MlKitChatTranslationEngine(
            context = app,
            cache = BoundedTranslationCache(maxEntries = prefs.deviceTierDefaults.translationCacheMaxEntries),
            governance = translationModelGovernance,
            maxCachedTranslators = prefs.deviceTierDefaults.maxLiveTranslators,
            errorMessageProvider = chatTranslationErrorMessage,
        ),
        scope = scope,
        targetLanguageProvider = { chatTranslationTargetLanguage.value },
        wifiOnlyProvider = { chatTranslationWifiOnly.value },
        isMeteredNetworkProvider = { networkMonitor.isMetered.value },
        governance = translationModelGovernance,
        errorMessageProvider = chatTranslationErrorMessage,
        maxMessageStates = prefs.deviceTierDefaults.maxTranslationMessageStates,
    ).also { chatTranslationControllerRef = it }
    val chatAiDigestEnabled = MutableStateFlow(prefs.chatAiDigestEnabled)
    val chatAiSmartReplyEnabled = MutableStateFlow(prefs.chatAiSmartReplyEnabled)
    val chatAiSmartReplyAutoSend = MutableStateFlow(prefs.chatAiSmartReplyAutoSend)
    val chatAiDigestUnreadThreshold = MutableStateFlow(prefs.chatAiDigestUnreadThreshold)
    val chatAiWifiOnly = MutableStateFlow(prefs.chatAiWifiOnly)
    val chatAiOptOutThreadIds = MutableStateFlow(prefs.chatAiOptOutThreadIds)
    val chatAiModelGovernance = ChatAiModelGovernance(
        wifiOnlyProvider = { chatAiWifiOnly.value },
        isMeteredNetworkProvider = { networkMonitor.isMetered.value },
        freeDiskBytesProvider = { queryFreeDiskBytesFor(app.filesDir) },
        minFreeDiskBytesProvider = {
            maxOf(
                caches.diskSpacePolicy().minFreeDiskBytes,
                prefs.deviceTierDefaults.minFreeDiskForModelDownloadMb.toLong() * AssetCacheManager.BYTES_PER_MIB,
            )
        },
        nativeMlKitAllowedProvider = { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled },
    )
    val chatIntelligenceController = ChatIntelligenceController(
        engine = MlKitChatIntelligenceEngine(
            context = app,
            governance = chatAiModelGovernance,
            nativeMlKitAllowedProvider = { prefs.deviceTierDefaults.chatAiNativeMlKitEnabled },
        ),
        scope = scope,
        digestEnabledProvider = { chatAiDigestEnabled.value },
        smartReplyEnabledProvider = { chatAiSmartReplyEnabled.value },
        unreadThresholdProvider = { chatAiDigestUnreadThreshold.value },
        optedOutThreadsProvider = { chatAiOptOutThreadIds.value },
        selfDisplayNameProvider = { session.selfName },
        governance = chatAiModelGovernance,
        maxTrackedThreads = prefs.deviceTierDefaults.chatAiMaxTrackedThreads,
    )
    val commuteBriefingController = CommuteBriefingController(
        digestStatesProvider = { chatIntelligenceController.digestStates.value },
        spokenReadout = spokenReadout,
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        isHideLocationActive = { privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation()) },
        stringsProvider = { CommuteBriefingStrings.fromContext(app) },
    )
    val chatLogStore = ChatLogStore(
        rootDir = File(app.filesDir, "chat_logs"),
        maxLogBytes = prefs.deviceTierDefaults.chatLogMaxBytes,
        maxGlobalLogBytes = prefs.deviceTierDefaults.chatLogGlobalMaxBytes,
    ).also {
        chatLogStoreRef = it
        MobileMaterialCompiler.updateMaxCacheBytes(prefs.deviceTierDefaults.filamatCacheMaxBytes)
    }

    /** Account-scoped persistent drafts for unsaved notecard edits (title/body only). */
    val notecardDraftStore = NotecardDraftStore(
        rootDir = File(app.filesDir, "notecard_drafts"),
        maxDraftsPerAccount = prefs.deviceTierDefaults.notecardDraftMaxDraftsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.notecardDraftMaxBytes,
    ).also { notecardDraftStoreRef = it }
    val offlineInventorySnapshotStore = OfflineInventorySnapshotStore(
        rootDir = File(app.filesDir, OfflineInventorySnapshotStore.DIRECTORY_NAME),
        maxBytesPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxBytesPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.inventorySnapshotMaxTotalBytes,
        maxItemsPerAccount = prefs.deviceTierDefaults.inventorySnapshotMaxItemsPerAccount,
    ).also { offlineInventorySnapshotStoreRef = it }
    val groupNoticeDigestCacheStore = GroupNoticeDigestCacheStore(
        rootDir = File(app.filesDir, GroupNoticeDigestCacheStore.DIRECTORY_NAME),
    ).also { groupNoticeDigestCacheStoreRef = it }
    private val groupNoticeDigestMemoryLock = Any()
    private val _cachedGroupNoticeDigest = MutableStateFlow<GroupNoticeDigestSnapshot?>(null)
    val cachedGroupNoticeDigest: StateFlow<GroupNoticeDigestSnapshot?> = _cachedGroupNoticeDigest.asStateFlow()
    private val _digestReadNoticeIds = MutableStateFlow<Set<UUID>>(emptySet())
    val digestReadNoticeIds: StateFlow<Set<UUID>> = _digestReadNoticeIds.asStateFlow()
    private val _digestAttachmentStates = MutableStateFlow<Map<UUID, NoticeAttachmentState>>(emptyMap())
    val digestAttachmentStates: StateFlow<Map<UUID, NoticeAttachmentState>> = _digestAttachmentStates.asStateFlow()

    @Volatile
    var loadedDigestAccountScope: String? = null
        private set
    val lindenLedgerStore = LindenLedgerStore(
        rootDir = File(app.filesDir, "linden_ledger"),
        maxRecords = prefs.deviceTierDefaults.lindenLedgerMaxRecordsPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.lindenLedgerMaxBytes,
    ).also { lindenLedgerStoreRef = it }
    val performanceDeckStore = PerformanceDeckStore(
        rootDir = PerformanceDeckStore.defaultRootDir(app),
    ).also { performanceDeckStoreRef = it }
    private val performanceDeckController = ViewerHostPerformanceDeckController(
        store = performanceDeckStore,
        scope = scope,
        sessionProvider = { session },
        playBookmarkLocallyAction = { bookmark ->
            parcelAudio.playBookmark(bookmark.id)
        },
        hideLocationProvider = {
            privacyShieldState.value.effectiveHideLocation(rlvaEnabled.value && !session.rlva.canShowLocation())
        },
        onLiveSetNotificationChanged = { _ -> if (ViewerService.isRunning && !ViewerService.stopPending) syncForegroundService() },
        stringResolver = PerformanceDeckStringResolver.forContext(app),
    )
    val performanceDeckState: StateFlow<PerformanceDeckUiState> = performanceDeckController.state
    val rentLeaseStore = RentLeaseStore(
        rootDir = File(app.filesDir, RentLeaseStore.DIRECTORY_NAME),
    ).also { rentLeaseStoreRef = it }
    val landWatchdog = LandWatchdogController(
        context = app,
        store = rentLeaseStore,
        scope = scope,
    )
    val lindenLedger = LindenLedgerController(
        store = lindenLedgerStore,
        prefs = prefs,
        scope = scope,
        onConfirmedOutgoingObjectPayment = { accountKey, notice ->
            val pos = session.agentPosition.value
            val _ = landWatchdog.onConfirmedOutgoingObjectPayment(
                accountKey = accountKey,
                notice = notice,
                currentRegionName = session.region.value?.name.orEmpty(),
                localX = pos?.x?.toInt() ?: 128,
                localY = pos?.y?.toInt() ?: 128,
                localZ = pos?.z?.toInt() ?: 25,
                gridHost = activeGridCacheKey.value,
            )
        },
    )
    val hopItineraryStore = HopItineraryStore(app).also { hopItineraryStoreRef = it }
    val hopItineraryController = HopItineraryController(
        store = hopItineraryStore,
        activeGridScopeProvider = { prefs.resolveGridScope(activeGridCacheKey.value) },
        normalizeGridScope = { raw -> prefs.resolveGridScope(raw) },
        launchTeleport = { stop ->
            val landmarkUuid = stop.landmarkAssetId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            preTeleportReadinessCoordinator.requestTeleport(
                PreTeleportRequest(
                    displayTitle = stop.title.takeIf { it.isNotBlank() } ?: stop.regionName,
                    regionName = stop.regionName,
                    x = stop.x,
                    y = stop.y,
                    z = stop.z,
                    origin = PreTeleportOrigin.HOP_ITINERARY,
                    hopStopId = stop.id,
                    executeTeleport = {
                        if (landmarkUuid != null && session.state.value == ConnectionState.CONNECTED) {
                            session.teleportToLandmark(landmarkUuid, stop.title)
                        } else {
                            session.teleport(
                                stop.regionName,
                                stop.x.toFloat(),
                                stop.y.toFloat(),
                                stop.z.toFloat(),
                            )
                        }
                    },
                ),
            )
        },
        cancelActiveTeleport = { session.cancelTeleportSession() },
    )

    /** Shared pre-teleport crowd readiness coordinator intercepting all teleport entry points. */
    val preTeleportReadinessCoordinator: PreTeleportReadinessCoordinator = PreTeleportReadinessCoordinator(
        scope = scope,
        currentRegionProvider = { session.region.value },
        deviceTierProvider = { deviceTier },
        mapBlocksProvider = { session.mapBlocks.value },
        mapBlocksFetchedAtMsProvider = { session.mapBlocksFetchedAtMs.value },
        probeByGridCoords = { gridX, gridY, timeoutMs ->
            if (session.state.value != ConnectionState.CONNECTED) {
                null
            } else {
                session.requestMapBlocks(gridX, gridX, gridY, gridY)
                withTimeoutOrNull(timeoutMs) {
                    session.mapBlocks
                        .drop(1)
                        .mapNotNull { blocks -> blocks[gridX to gridY] }
                        .first()
                } ?: session.mapBlocks.value[gridX to gridY]
            }
        },
        probeByRegionName = { regionName, timeoutMs ->
            if (session.state.value != ConnectionState.CONNECTED) {
                null
            } else {
                val results = session.searchRegionsByName(regionName, timeoutMs = timeoutMs)
                results.firstOrNull { it.name.equals(regionName, ignoreCase = true) }
                    ?: results.singleOrNull()
            }
        },
        onArmSafeArrival = { regionName ->
            setSafeArrivalOverrideActive(active = true, targetRegionName = regionName)
        },
        onDeferHopStop = { stopId ->
            val _ = hopItineraryController.deferStopAndAdvance(stopId)
        },
        onBeforeSafeArrivalTeleport = { enableCrowdDiet ->
            if (enableCrowdDiet && tryOnSandboxController.session.value == null) {
                val _ = crowdDietController.startCrowdDiet(
                    preset = CrowdDietPreset.UNDER_80K_ARC,
                    complexityReport = resolveSelfAvatarComplexity(),
                )
            }
        },
    )

    val preTeleportReadinessPrompt: StateFlow<PreTeleportReadinessPrompt?> =
        preTeleportReadinessCoordinator.pendingPrompt
    val outfitLookbookStore = OutfitLookbookStore(
        rootDir = File(app.filesDir, "outfit_lookbook"),
        prefs = prefs,
        maxTotalBytes = prefs.deviceTierDefaults.outfitLookbookMaxBytes,
        maxFilesPerAccount = prefs.deviceTierDefaults.outfitLookbookMaxFilesPerAccount,
    ).also { outfitLookbookStoreRef = it }
    val snapshotJournalStore = SnapshotJournalStore(
        rootDir = File(app.filesDir, "snapshot_journal"),
        maxTotalBytes = prefs.deviceTierDefaults.snapshotJournalMaxBytes,
        maxEntriesPerAccount = prefs.deviceTierDefaults.snapshotJournalMaxEntriesPerAccount,
    ).also { snapshotJournalStoreRef = it }
    val spatialPinStore = SpatialPinStore(
        rootDir = File(app.filesDir, "spatial_pins"),
    ).also { spatialPinStoreRef = it }
    val scriptDialogShortcutsStore = ScriptDialogShortcutsStore(
        rootDir = File(app.filesDir, "script_dialog_shortcuts"),
    )
    val gestureSoundboardStore = GestureSoundboardStore(
        rootDir = File(app.filesDir, "gesture_soundboard"),
    )
    val pendingSpatialPinImport = MutableStateFlow<PendingSpatialPinImport?>(null)
    var offlineOutboxStore = OfflineOutboxStore(
        rootDir = File(app.filesDir, "offline_outbox"),
        maxCachedPeersPerAccount = prefs.deviceTierDefaults.offlineOutboxMaxCachedPeersPerAccount,
        maxTotalBytes = prefs.deviceTierDefaults.offlineOutboxMaxBytes,
        maxStagedBuildBytes = prefs.deviceTierDefaults.offlineOutboxStagedBuildsMaxBytes,
    ).also { offlineOutboxStoreRef = it }
        set(value) {
            field = value
            offlineOutboxStoreRef = value
        }
    val studioBuildSyncManifestStore = FileStudioBuildSyncManifestStore(
        rootDir = File(app.filesDir, "studio_build_sync"),
        maxTotalBytes = prefs.deviceTierDefaults.studioBuildSyncManifestMaxBytes,
        freeSpaceProvider = ::queryFreeDiskBytesFor,
    ).also { studioBuildSyncManifestStoreRef = it }
    var offlineOutboxGatewayOverride: OfflineOutboxSyncGateway? = null
    val pendingOutboxItems = MutableStateFlow<List<OfflineOutboxItem>>(emptyList())
    val outboxReviewBannerVisible = MutableStateFlow(false)
    val outboxReviewSheetOpen = MutableStateFlow(false)
    val outboxSyncing = MutableStateFlow(false)
    val outboxSyncNotice = MutableStateFlow<String?>(null)
    private var outboxLoadJob: Job? = null
    private var outboxSyncJob: Job? = null
    var appSearchIndexManager = AppSearchIndexManager(
        context = app,
        initialMaxLandmarks = prefs.deviceTierDefaults.appSearchMaxLandmarks,
        initialMaxFriends = prefs.deviceTierDefaults.appSearchMaxFriends,
    )
    var appSearchFriendsSyncDebounceMs: Long
        get() = appSearchSyncController.friendsSyncDebounceMs
        set(value) {
            appSearchSyncController.friendsSyncDebounceMs = value
        }
    var appSearchLandmarksSyncDebounceMs: Long
        get() = appSearchSyncController.landmarksSyncDebounceMs
        set(value) {
            appSearchSyncController.landmarksSyncDebounceMs = value
        }
    var appSearchOutfitsSyncDebounceMs: Long
        get() = appSearchSyncController.outfitsSyncDebounceMs
        set(value) {
            appSearchSyncController.outfitsSyncDebounceMs = value
        }
    val pinnedOutfitIds = MutableStateFlow<Set<UUID>>(emptySet())
    val outfitTagsByFolder = MutableStateFlow<Map<UUID, List<OutfitTag>>>(emptyMap())
    val outfitColorsByFolder = MutableStateFlow<Map<UUID, List<Int>>>(emptyMap())
    val outfitWearHistoryByFolder = MutableStateFlow<Map<UUID, app.linkpoint.viewer.data.OutfitWearHistory>>(emptyMap())
    val contactSetState = MutableStateFlow(prefs.loadContactSets(activeAccountKey()))
    val vipFriendIds = MutableStateFlow(prefs.loadVipFriendIds(activeAccountKey()))
    val avatarMarkColors = MutableStateFlow<Map<UUID, MiniMapMarkColor>>(emptyMap())
    private val recentPeoplePersistenceLock = Any()
    private var recentPeopleBoundAccountScope: String? = null
    private var lastPersistedRecentAccountScope: String? = null
    private var lastPersistedRecentPeople: List<app.linkpoint.core.RecentPerson>? = null
    private val teleportRallyController = ViewerHostTeleportRallyController(this)
    val activeTeleportRally: StateFlow<TeleportRallyState?> = teleportRallyController.activeTeleportRally
    val outfitThumbnailRevision = MutableStateFlow(0L)
    private var chatHydrationJob: kotlinx.coroutines.Job? = null
    val shortcutOutfitEquipCoordinator = ShortcutOutfitEquipCoordinator(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        awaitWearablesSynced = { timeoutMs -> session.awaitWearablesSynced(timeoutMs) },
        wearOutfitFolder = { folderId, replace ->
            val res = session.wearOutfitFolderResult(folderId, replace)
            if (res.isSuccess) {
                recordOutfitWear(folderId, fallbackName = session.inventory.value.folders[folderId]?.name)
            }
            res
        },
        formatOutcome = { result ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            InventoryActionLogic.formatOutfitActionOutcome(
                context = localizedContext,
                result = result,
                fallbackErrorMessage = localizedContext.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_FAILED)),
            ) { ok -> ok.toUserMessage() }
        },
        postErrorNotice = { message ->
            session.postErrorNotice(
                message = message,
                expectedUserError = true,
            )
        },
    )
    val eventReadyKitCoordinator = EventReadyKitCoordinator(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        currentGridScope = { prefs.resolveGridScope(activeGridCacheKey.value) },
        normalizeGridScope = prefs::resolveGridScope,
        currentRegionFlow = session.region,
        equipOutfit = { folderId, awaitWearablesSync ->
            shortcutOutfitEquipCoordinator.launchEquip(
                folderId = folderId,
                awaitWearablesSync = awaitWearablesSync,
            )
        },
        findLookPreset = { presetId ->
            savedLookPresets.value.firstOrNull { it.id == presetId }
        },
        applyLookPreset = { preset ->
            applySavedLookPreset(preset)
        },
        requestTeleport = { request ->
            preTeleportReadinessCoordinator.requestTeleport(request)
        },
        executeTeleport = { regionName, x, y, z ->
            session.teleport(regionName = regionName, x = x, y = y, z = z)
        },
        resolveInviteTargets = { friendIds ->
            val friendsById = session.friends.value.associateBy { it.id }
            val online = ArrayList<Pair<UUID, String>>()
            val offline = ArrayList<Pair<UUID, String>>()
            for (id in friendIds) {
                val friend = friendsById[id]
                val name = friend?.name?.takeIf { it.isNotBlank() }
                    ?: session.knownName(id)?.takeIf { it.isNotBlank() }
                    ?: id.toString().take(8)
                if (friend?.online == true) {
                    online += id to name
                } else {
                    offline += id to name
                }
            }
            online to offline
        },
        startTeleportRally = { title, onlineTargets, offlineTargets, message, sendOfflineSlurl ->
            teleportRallyController.startTeleportRally(
                title = title,
                onlineTargets = onlineTargets,
                offlineTargets = offlineTargets,
                message = message,
                sendOfflineSlurl = sendOfflineSlurl,
            )
        },
        postNotice = { message ->
            session.postErrorNotice(
                message = message,
                expectedUserError = true,
            )
        },
        formatMissingOutfitNotice = { label ->
            LocalizedContextProvider.wrap(app).getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_OUTFIT_NOTICE),
                label,
            )
        },
        formatMissingLookPresetNotice = { name ->
            LocalizedContextProvider.wrap(app).getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_MISSING_LOOK_NOTICE),
                name,
            )
        },
        formatInviteMessage = { eventTitle ->
            val localized = LocalizedContextProvider.wrap(app)
            if (eventTitle.isNotBlank()) {
                localized.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_WITH_TITLE),
                    eventTitle,
                )
            } else {
                localized.getString(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_READY_KIT_INVITE_MESSAGE_DEFAULT),
                )
            }
        },
        navigateToWorld = { requestAppNavigation(tab = "WORLD") },
    )
    val roleplayController = RoleplaySessionController(
        scope = scope,
        isConnected = { session.state.value == ConnectionState.CONNECTED },
        wearOutfitFolder = { folderId, replace ->
            val res = session.wearOutfitFolderResult(folderId, replace)
            if (res.isSuccess) {
                recordOutfitWear(folderId, fallbackName = session.inventory.value.folders[folderId]?.name)
            }
            res
        },
        selectAoSet = { setId ->
            val exists = aoProfile.value.sets.any { it.id == setId }
            if (exists) {
                selectAoSet(setId)
            }
            exists
        },
        sendTitlerCommand = { channel, command ->
            session.sendChat(text = command, chatType = 1, channel = channel)
        },
        formatOutfitOutcome = { result ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            InventoryActionLogic.formatOutfitActionOutcome(
                context = localizedContext,
                result = result,
                fallbackErrorMessage = ViewerHostBridge.getString(localizedContext, ViewerHostStringKey.OUTFITS_ACTION_FAILED),
            ) { ok -> ok.toUserMessage() }
        },
        formatSwitchOutcomeSummary = { outcome ->
            val localizedContext = LocalizedContextProvider.wrap(app)
            if (outcome.hasPartialFailures) {
                ViewerHostBridge.getString(
                    localizedContext,
                    ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_PARTIAL,
                    outcome.persona.displayName,
                    outcome.failures.joinToString("; ") { it.toUiText().asString(localizedContext) },
                )
            } else {
                ViewerHostBridge.getString(
                    localizedContext,
                    ViewerHostStringKey.ROLEPLAY_PERSONA_SWITCH_DONE,
                    outcome.persona.displayName,
                )
            }
        },
        onSwitchOutcomePublished = { outcome, summary ->
            if (outcome.hasPartialFailures) {
                session.postErrorNotice(message = summary, expectedUserError = true)
            } else {
                session.appendSystemMessage(summary)
            }
        },
        loadPersonas = { avatarId, gridScope ->
            prefs.loadRoleplayPersonas(avatarId, gridScope)
        },
        savePersonas = { avatarId, state, gridScope ->
            prefs.saveRoleplayPersonas(
                avatarId = avatarId,
                state = state,
                gridScope = gridScope,
            )
        },
        resolveAvatarId = ::resolveRoleplayAvatarId,
        resolveGridScope = { activeGridCacheKey.value },
        syncChatOutboundOptions = ::syncChatOutboundOptionsToSession,
    )
    val roleplayPersonas: StateFlow<List<RoleplayPersona>> = roleplayController.roleplayPersonas
    val activeRoleplayPersonaId: StateFlow<String?> = roleplayController.activeRoleplayPersonaId
    val roleplayOocMode: StateFlow<Boolean> = roleplayController.roleplayOocMode
    val roleplayOocStyle: StateFlow<OocBracketStyle> = roleplayController.roleplayOocStyle
    val localChatRange: StateFlow<LocalChatRange> = roleplayController.localChatRange
    val roleplaySwitchStatus: StateFlow<String?> = roleplayController.roleplaySwitchStatus
    private val groupChatHydratedForSession = java.util.concurrent.atomic.AtomicBoolean(false)
    private val aoLock = Any()
    private val aoController = ClientAoController()
    private val _aoMouselookActive = MutableStateFlow(false)
    val aoProfile = MutableStateFlow(AoProfile())
    val aoRuntime = MutableStateFlow(AoRuntimeState())
    private val poseStandLock = Any()
    private val poseStandController = PoseStandController(
        initialStance = PoseStandStance.fromId(prefs.poseStandSelectedStance),
        initialAutoStand = prefs.poseStandAutoStand,
    )
    private val _poseStandState = MutableStateFlow(poseStandController.state)
    val poseStandState: StateFlow<PoseStandState> = _poseStandState.asStateFlow()
    private val tryOnSandboxController = TryOnSandboxController(
        gateway = object : TryOnSandboxGateway {
            override fun captureSnapshot(): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(resolveSelfAvatarComplexity())

            override fun computeDiff(
                baseline: app.linkpoint.core.TryOnOutfitSnapshot,
            ): app.linkpoint.core.TryOnOutfitDiff = session.computeTryOnDiff(baseline, resolveSelfAvatarComplexity())

            override suspend fun revertToSnapshot(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
            ): app.linkpoint.core.TryOnRevertResult = session.revertToTryOnSnapshotResult(snapshot)

            override suspend fun restoreWearableSlotOrder(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
                slot: app.linkpoint.core.model.WearableType,
            ): OutfitActionResult = session.restoreTryOnWearableSlotOrderResult(snapshot, slot)

            override fun detachAttachment(itemId: UUID, pointName: String): OutfitActionResult = session.detachInventoryItemResult(itemId, pointName)

            override suspend fun validateRestoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult = session.validateTryOnAttachmentRestoreResult(itemId, pointId)

            override suspend fun restoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult = session.restoreTryOnAttachmentItemResult(itemId, pointId)

            override fun takeOffWearable(itemId: UUID): OutfitActionResult = session.takeOffWearableItemResult(itemId)

            override suspend fun restoreWearable(
                itemId: UUID,
                slot: app.linkpoint.core.model.WearableType,
            ): OutfitActionResult = session.restoreTryOnWearableItemResult(itemId, slot)
        },
    )

    /** Live in-memory Try-On Sandbox session state, or null when no try-on session is active. */
    val tryOnSession: StateFlow<TryOnSessionState?> = tryOnSandboxController.session

    /** Post-session filing or trash-demo handoff state emitted after Keep & File or full Revert. */
    val tryOnHandoff: StateFlow<TryOnPostSessionHandoff?> = tryOnSandboxController.handoff

    private val crowdDietController = CrowdDietController(
        gateway = object : CrowdDietGateway {
            override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED

            override fun isTryOnSessionActive(): Boolean = tryOnSandboxController.session.value != null

            override fun captureSnapshot(
                complexityReport: AvatarComplexityReport?,
            ): app.linkpoint.core.TryOnOutfitSnapshot = session.captureTryOnSnapshot(complexityReport ?: resolveSelfAvatarComplexity())

            override fun resolveComplexity(): AvatarComplexityReport? = resolveSelfAvatarComplexity()

            override fun isDetachBlockedByRlva(
                itemId: UUID?,
                localId: Long?,
                pointId: Int,
            ): String? = session.checkCrowdDietDetachRlva(itemId = itemId, localId = localId, pointId = pointId)

            override suspend fun shedAttachments(
                targets: List<app.linkpoint.core.CrowdDietDetachTarget>,
            ): app.linkpoint.core.CrowdDietDetachBatchResult = session.shedAttachmentsForCrowdDietResult(targets)

            override suspend fun restoreShedAttachments(
                snapshot: app.linkpoint.core.TryOnOutfitSnapshot,
                shedItemIds: Set<UUID>,
            ): app.linkpoint.core.TryOnRevertResult = session.revertToTryOnSnapshotResult(
                snapshot = snapshot,
                onlyRestoreAttachmentIds = shedItemIds,
            )
        },
    )

    /** Live strictly-in-memory Crowd Diet session state. */
    val crowdDietState: StateFlow<CrowdDietSessionState> = crowdDietController.state

    private val boxUnpackCoordinator = BoxUnpackCoordinator(
        scope = scope,
        gateway = object : BoxUnpackGateway {
            override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED
            override fun selfId(): UUID? = session.selfId
            override fun activeGroupId(): UUID? = session.activeGroupId.value
            override fun sceneSnapshot(): List<SimObject> = session.scene.snapshot()
            override fun objectProperties(): Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value
            override fun taskInventoryStates(): Map<UUID, TaskInventoryLoadState> = session.taskInventoryStates.value
            override fun taskInventories(): Map<UUID, List<TaskInventoryItem>> = session.taskInventories.value
            override val inventoryDeliveries get() = session.inventoryDeliveries
            override fun folderItemIds(folderId: UUID): Set<UUID> = session.inventory.value.items[folderId].orEmpty().mapTo(HashSet()) { it.id }
            override fun resolveInventoryItem(item: InventoryItem): InventoryItem = session.inventory.value.resolveItem(item)
            override fun isWritableUnpackParent(item: InventoryItem): Boolean = isWritableUnpackParentFolder(session.inventory.value, item)
            override fun receivedItemsOrObjectsFolderId(): UUID = resolvePersonalUnpackFallbackFolderId(
                session.inventory.value,
                session.receivedItemsOrObjectsFolderId(),
            )
            override fun objectsFolderId(): UUID? = session.inventory.value.personalSystemFolderId(6)
                ?: session.inventory.value.rootId
            override fun canRez(): Boolean = !rlvaEnabled.value || session.rlva.canRez()
            override fun rezInventoryItem(item: InventoryItem): Vec3 = session.rezInventoryItem(item)
            override fun inspectObject(localId: Long) = session.inspectObject(localId)
            override fun requestTaskInventory(localId: Long) = session.requestTaskInventory(localId)
            override suspend fun createInventoryFolderAsync(parentId: UUID, name: String): UUID = session.createInventoryFolderAsync(parentId, name)
            override suspend fun removeInventoryFolderAsync(folderId: UUID) = session.removeInventoryFolderAsync(folderId)
            override fun copyTaskInventoryToFolder(localId: Long, folderId: UUID, itemId: UUID) = session.copyTaskInventoryToFolder(localId, folderId, itemId)
            override suspend fun fetchInventoryFolder(folderId: UUID, force: Boolean) = session.fetchInventoryFolder(folderId, force = force)
            override fun sceneContext(): BoxUnpackSceneContext? {
                if (!isConnected()) return null
                val agent = session.selfId ?: return null
                val sessionId = runCatching { session.sessionId }.getOrNull() ?: return null
                val handle = session.region.value?.handle?.takeIf { it != 0L } ?: return null
                return BoxUnpackSceneContext(agent, sessionId, handle)
            }

            override fun takeObjectIfCurrent(localId: Long, fullId: UUID, context: BoxUnpackSceneContext): Boolean = session.takeObjectIfCurrent(localId, fullId, context.agentId, context.sessionId, context.regionHandle)
            override suspend fun wearFolderOutfitItemsResult(folderId: UUID): OutfitActionResult = session.wearFolderOutfitItemsResult(folderId)
            override suspend fun tryOnFolderOutfitItemsResult(folderId: UUID, demoName: String): OutfitActionResult = tryOnSandboxController.tryOnFolder(folderId, demoName) {
                session.wearFolderOutfitItemsResult(folderId)
            }
        },
        messages = BoxUnpackMessages(
            unpackedItemFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.UNPACK_FALLBACK_ITEM) },
            unpackedObjectFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.UNPACK_FALLBACK_OBJECT) },
            itemFallback = { ViewerHostBridge.getString(app, ViewerHostStringKey.NOTECARD_ASSET_TYPE_ITEM) },
        ),
        onUnpackSucceeded = {
            playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
        },
    )
    val unpackProgress: StateFlow<UnpackProgressState> = boxUnpackCoordinator.unpackProgress
    private val _activeAssetUpload = MutableStateFlow<BackgroundTaskLiveUpdateState.AssetUpload?>(null)
    val activeAssetUpload: StateFlow<BackgroundTaskLiveUpdateState.AssetUpload?> = _activeAssetUpload.asStateFlow()

    fun reportAssetUploadQuoteState(
        quoteState: app.linkpoint.viewer.ui.UploadQuoteState,
        stage: AssetUploadLiveUpdateStage = AssetUploadLiveUpdateStage.UPLOADING,
    ) {
        _activeAssetUpload.value = BackgroundTaskLiveUpdateState.fromUploadQuoteState(quoteState, stage)
    }
    val palette: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolvePaletteKey(prefs.paletteKey))
    val customTheme: MutableStateFlow<CustomTheme?> = MutableStateFlow(
        CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER))),
    )
    val layout: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolveLayoutPackKey(prefs.layoutKey))
    val appLanguageTag: MutableStateFlow<String> = MutableStateFlow(
        AppLocaleController.readInitialTag(app, prefs),
    )
    internal val _shareLanguageWithObjects: MutableStateFlow<Boolean> = MutableStateFlow(
        prefs.shareLanguageWithObjects,
    )
    val shareLanguageWithObjects: StateFlow<Boolean> = _shareLanguageWithObjects.asStateFlow()

    /** Layout pack switcher backed by persisted per-pack panel/slot overrides in [Prefs]. */
    val layoutPackSwitcher: LpLayoutPackSwitcher = LpLayoutPackSwitcher
    val layoutPackController = LayoutPackStateController(
        initialPackKey = layout.value,
        initialPaletteKey = palette.value,
        loadOverrides = { prefs.layoutPackOverrides },
        saveOverrides = { prefs.layoutPackOverrides = it },
        switcher = layoutPackSwitcher,
    )

    /** Active per-pack [LpLayoutState] managed by [LpLayoutPackSwitcher] and persisted via `mergeSave`. */
    val layoutState: StateFlow<LpLayoutState> = layoutPackController.layoutState

    /** Set of panel IDs currently rolled up (shaded) to their titlebar strip in desktop floaters mode. */
    val shadedLayoutPanels: StateFlow<Set<String>> = layoutPackController.shadedPanels

    /** Dynamic-sky IBL flag (design §6): on by default; Settings → Graphics toggles it. */
    val dynamicSkyIbl = MutableStateFlow(prefs.dynamicSkyIbl)

    /** Shadow detail (design §6, E-3 spot shadows): 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors. */
    val shadowDetail = MutableStateFlow(prefs.shadowDetail)

    /** Glow / bloom (design §6, E-5): the viewer's RenderGlow, on by default. */
    val glowOn = MutableStateFlow(prefs.glowOn)

    /** Projected in-world `llSetText` object hover text overlay toggle (default on). */
    val showHoverText = MutableStateFlow(prefs.showHoverText)

    /** Projected nearby avatar nameplate overlay toggle (default on, gated by RLVa). */
    val showAvatarNameplates = MutableStateFlow(prefs.showAvatarNameplates)

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    val hideLookAtFromOthers = MutableStateFlow(prefs.hideLookAtFromOthers)

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    val dontSendAnyLookAt = MutableStateFlow(prefs.dontSendAnyLookAt)

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    val showLookAtCrosshairs = MutableStateFlow(prefs.showLookAtCrosshairs)

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    val showLookAtNames = MutableStateFlow(prefs.showLookAtNames)

    /** Hide the resident's own LookAt crosshair reticle. */
    val hideOwnLookAtCrosshair = MutableStateFlow(prefs.hideOwnLookAtCrosshair)

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    val showLookAtLines = MutableStateFlow(prefs.showLookAtLines)

    /** Projected in-world overhead chat bubbles toggle (default on, gated by RLVa and Privacy Shield). */
    val showChatBubbles = MutableStateFlow(prefs.showChatBubbles)

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    val chatBubbleOpacity = MutableStateFlow(prefs.chatBubbleOpacity)

    /** Fade duration in seconds (`5`, `12`, or `20`) for in-world overhead chat bubbles. */
    val chatBubbleFadeSeconds = MutableStateFlow(prefs.chatBubbleFadeSeconds)

    /** Whether speaking scripted in-world objects also display overhead chat bubbles. */
    val showObjectChatBubbles = MutableStateFlow(prefs.showObjectChatBubbles)

    init {
        WorldPicker.configureForTier(deviceTier)
        syncLookAtPrivacyToSession()
    }

    /** 3D and minimap parcel property lines overlay toggle (default off). */
    val showPropertyLines = MutableStateFlow(prefs.showPropertyLines)

    /** 3D and minimap land ownership tint overlay toggle (default off). */
    val showLandOwners = MutableStateFlow(prefs.showLandOwners)

    /** 3D parcel ban-line fence visibility mode (default hidden). */
    val banLineMode = MutableStateFlow(prefs.banLineMode)

    /** Filament anti-aliasing mode (`Off`, `FXAA`, `TAA`, `MSAA 4x`). */
    val antiAliasingMode = MutableStateFlow(prefs.antiAliasingMode)

    /** Filament Screen-Space Ambient Occlusion quality (`Off`, `Low`, `Medium`, `High`). */
    val ssaoQuality = MutableStateFlow(prefs.ssaoQuality)

    /** Filament Screen-Space Reflections toggle (active when Dynamic Sky IBL is also on). */
    val ssrEnabled = MutableStateFlow(prefs.ssrEnabled)

    /** User preference for glTF 2.0 PBR materials and PBR terrain (auto-disabled on Vulkan < 1.2). */
    val pbrMaterialsEnabled = MutableStateFlow(prefs.pbrMaterialsEnabled)

    /** Interior bounce-light level 0..2 (Afterlight study; preset-driven). */
    val bounceLightLevel = MutableStateFlow(prefs.bounceLightLevel)

    /** Adaptive exposure + filmic tonemap (Afterlight study; preset-driven). */
    val adaptiveExposure = MutableStateFlow(prefs.adaptiveExposure)

    /** Firestorm-compatible RLVa toggle — strictly OFF by default. */
    val rlvaEnabled = MutableStateFlow(prefs.rlvaEnabled)

    /** Opt-in Lovense Standard API local bridge configuration — strictly OFF by default. */
    val lovenseConfig = MutableStateFlow(prefs.loadLovenseConfig())
    val lovenseStatus: StateFlow<LovenseStatusSnapshot> get() = session.lovenseStatus

    /** Firestorm-compatible LSL Client Bridge configuration and live connection status. */
    val lslBridgeConfig = MutableStateFlow(prefs.loadLslBridgeConfig())
    val lslBridgeStatus: StateFlow<LslBridgeStatusSnapshot> get() = session.lslBridgeStatus

    /** Policy controlling which object owners may issue RLVa `@commands` — defaults to [RlvaOwnerVerificationMode.OWNER_ONLY]. */
    val rlvaOwnerVerificationMode = MutableStateFlow(prefs.rlvaOwnerVerificationMode)

    /** User-configured allowlist of trusted foreign owner UUIDs for [RlvaOwnerVerificationMode.TRUSTED_OWNERS]. */
    val rlvaTrustedOwners = MutableStateFlow(prefs.loadRlvaTrustedOwners())

    /** Grid-scoped RLVa command category trust policy and preset profile. */
    val rlvaTrustPolicy = MutableStateFlow(prefs.loadRlvaTrustPolicy())

    /** Configurable GPU texture VRAM budget in MB (default 256 MB). */
    val vramBudgetMb = MutableStateFlow(prefs.vramBudgetMb)

    /** Maximum decoded texture dimension in pixels ({128, 256, 512, 1024}, capped by memory tier). */
    val maxTextureDimension = MutableStateFlow(textures.maxDimension)

    /** Max Avatar Complexity (ARC) before JellyDoll silhouette fallback (default 120,000). */
    val maxAvatarComplexity = MutableStateFlow(prefs.maxAvatarComplexity)

    /** Avatar physics simulation detail (`0f..1f`, matching SL `RenderAvatarPhysicsLODFactor`). */
    val avatarPhysicsDetail = MutableStateFlow(prefs.avatarPhysicsDetail)

    /** Always render friends in full detail even above the global ARC ceiling (default false). */
    val alwaysShowFriends = MutableStateFlow(prefs.alwaysShowFriends)

    /** Per-avatar JellyDoll / Always-Render override records with optional cached display names (persisted in [Prefs], LRU-bounded to 500). */
    val avatarOverrideRecords = MutableStateFlow<Map<UUID, AvatarOverrideRecord>>(prefs.loadAvatarOverrideRecords())

    /** Per-avatar JellyDoll / Always-Render overrides (persisted in [Prefs], LRU-bounded to 500). */
    val avatarOverrides = MutableStateFlow<Map<UUID, AvatarRenderOverride>>(
        avatarOverrideRecords.value.mapValues { it.value.override },
    )

    /**
     * Client-side Asset Blacklist store tracking session-only temporary derenders and
     * per-account/grid persisted permanent blacklist entries.
     */
    val assetBlacklistStore = AssetBlacklistStore(
        initialPermanent = prefs.loadAssetBlacklist(activeAccountKey(), legacyActiveAccountKey()),
    ).also {
        assetBlacklistStoreRef = it
        mediaDomainFilterStore.loadPermanent(
            rules = prefs.loadMediaFilterRules(activeAccountKey(), legacyActiveAccountKey()),
            clearSession = false,
        )
    }

    /** Reactive Asset Blacklist snapshot observed by Filament/GLES renderers and AssetBlacklistScreen. */
    val assetBlacklist: StateFlow<AssetBlacklistSnapshot> = assetBlacklistStore.state

    /** Unified rolling-window GriefGuard anomaly detector writing session-only temporary quarantines. */
    val griefGuard = GriefGuardCoordinator(
        blacklistStore = assetBlacklistStore,
        selfAvatarIdProvider = { session.selfId },
        regionNameProvider = { session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—" },
        regionIdProvider = { session.region.value?.regionId },
        nameResolver = { session.knownName(it) },
    ).also { soundControllerRef?.setGriefGuard(it) }

    /** Reactive GriefGuard incident and quarantine state observed by WorldScreen overlays and tray. */
    val griefGuardState: StateFlow<GriefGuardState> = griefGuard.state

    /** OpenXR-ready stereoscopic side-by-side preview toggle. */
    val stereoPreviewEnabled = MutableStateFlow(prefs.stereoPreviewEnabled)

    /** Hardware GPU bone skinning toggle (default on). */
    val gpuSkinningEnabled = MutableStateFlow(prefs.gpuSkinningEnabled)

    /** Sun/Moon shadow map resolution multiplier (0.5x..1.5x). */
    val shadowResolutionScale = MutableStateFlow(prefs.shadowResolutionScale)

    /** 3D viewport draw distance in meters (64..256m). */
    val drawDistanceMeters = MutableStateFlow(prefs.drawDistanceMeters)

    /** Maximum rendered objects in the 3D viewport (300..2000). */
    val maxDrawnObjects = MutableStateFlow(prefs.maxDrawnObjects)

    /** Mesh Level-of-Detail bias factor (0.5x..2.0x). */
    val lodFactor = MutableStateFlow(prefs.lodFactor)

    /** Filament GPU-timed dynamic resolution scaling toggle. */
    val dynamicResolutionEnabled = MutableStateFlow(prefs.dynamicResolutionEnabled)

    /** Battery Saver mode: reduces 3D render resolution and caps framerate to 30 FPS. */
    val batterySaverEnabled = MutableStateFlow(prefs.batterySaverEnabled)

    /** V-Sync & frame pacing mode (Adaptive, Strict, Low Latency). */
    val vsyncMode = MutableStateFlow(VSyncMode.byKey(prefs.vsyncModeKey))

    val _frameRateCap = MutableStateFlow(FrameRateCap.byKey(prefs.frameRateCapKey))

    /** Decoupled user frame-rate cap (Auto, 24, 30, 45, 60 FPS). */
    val frameRateCap: StateFlow<FrameRateCap> = _frameRateCap.asStateFlow()

    /** Predictive frustum mipmap preloading toggle (preloads low-res mipmaps before viewport entry). */
    val predictiveTexturePreloading = MutableStateFlow(prefs.predictiveTexturePreloading)

    /** Keep the 3D World scene warm in background when swapping to Chat/IM/Map/More tabs. */
    val keepWorldSceneInBackground = MutableStateFlow(prefs.keepWorldSceneInBackground)

    private val _worldTabActive = MutableStateFlow(false)

    /** True while the user is actively viewing the 3D World tab (including Split Cockpit). */
    val worldTabActive: StateFlow<Boolean> = _worldTabActive.asStateFlow()

    fun setWorldTabActive(active: Boolean) {
        _worldTabActive.value = active
    }

    private val _releaseParkedWorldSignal = MutableStateFlow(0L)

    /** Monotonic signal incremented when aggressive memory pressure should unmount a parked World viewport. */
    val releaseParkedWorldSignal: StateFlow<Long> = _releaseParkedWorldSignal.asStateFlow()

    /**
     * Configurable grace period before unmounting the 3D viewport and running constrained aggressive trim
     * after the app enters the background. Defaults to 10s, aligned with `AgentPause` background throttling.
     */
    var backgroundWorldTeardownGraceMs: Long = DEFAULT_BACKGROUND_WORLD_TEARDOWN_GRACE_MS

    private val backgroundWorldTeardownLock = Any()
    private var backgroundWorldTeardownJob: Job? = null

    private val _backgroundWorldTeardownActive = MutableStateFlow(false)

    /**
     * True once the app has remained in the background past [backgroundWorldTeardownGraceMs] with
     * [keepWorldSceneInBackground] disabled, signaling `Root` to unmount `worldViewport`.
     */
    val backgroundWorldTeardownActive: StateFlow<Boolean> = _backgroundWorldTeardownActive.asStateFlow()

    /** Opt-in Android Picture-in-Picture toggle (Settings → Graphics, default off). */
    val pictureInPictureEnabled = MutableStateFlow(prefs.pictureInPictureEnabled)

    private val _isInPictureInPictureMode = MutableStateFlow(false)

    /** True while [MainActivity] is currently displayed in an Android Picture-in-Picture window. */
    val isInPictureInPictureMode: StateFlow<Boolean> = _isInPictureInPictureMode.asStateFlow()

    /** Lumiya-style auto-reconnect: re-login at last location after an unexpected disconnect. */
    val autoReconnect = MutableStateFlow(prefs.autoReconnect)

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`, default `1500`). */
    val maxBandwidthKbps = MutableStateFlow(prefs.maxBandwidthKbps)
    val syncAndroidDndToBusy = MutableStateFlow(prefs.syncAndroidDndToBusy)
    val notifyPrivateIm = MutableStateFlow(prefs.notifyPrivateIm)
    val notifyVipFriendIm = MutableStateFlow(prefs.notifyVipFriendIm)
    val notifyGroupChat = MutableStateFlow(prefs.notifyGroupChat)
    val notifyLocalChat = MutableStateFlow(prefs.notifyLocalChat)
    val notifyInventoryOffers = MutableStateFlow(prefs.notifyInventoryOffers)
    val notifyWorldAlerts = MutableStateFlow(prefs.notifyWorldAlerts)
    val notifyRadarAlerts = MutableStateFlow(prefs.notifyRadarAlerts)
    val notifyMcpApprovals = MutableStateFlow(prefs.notifyMcpApprovals)
    val notifyEventReminders = MutableStateFlow(prefs.notifyEventReminders)
    val radarAlertChatRange = MutableStateFlow(prefs.radarAlertChatRange)
    val radarAlertDrawDistance = MutableStateFlow(prefs.radarAlertDrawDistance)
    val radarAlertRegion = MutableStateFlow(prefs.radarAlertRegion)
    val radarAlertLocalChat = MutableStateFlow(prefs.radarAlertLocalChat)
    val radarAlertToast = MutableStateFlow(prefs.radarAlertToast)
    val radarAlertSound = MutableStateFlow(prefs.radarAlertSound)
    val friendPresenceToast = MutableStateFlow(prefs.friendPresenceToast)
    val friendPresenceLocalChat = MutableStateFlow(prefs.friendPresenceLocalChat)
    val friendPresenceSound = MutableStateFlow(prefs.friendPresenceSound)
    val notifyIncomingVoiceCalls = MutableStateFlow(prefs.notifyIncomingVoiceCalls)
    val notifyMissedVoiceCalls = MutableStateFlow(prefs.notifyMissedVoiceCalls)
    val notifyAppUpdates = MutableStateFlow(prefs.notifyAppUpdates)
    val notifyChatBubbles = MutableStateFlow(prefs.notifyChatBubbles)
    val keywordAlertConfig = MutableStateFlow(prefs.loadKeywordAlertConfig())

    @Volatile
    private var cachedKeywordMatcherKey: Pair<KeywordAlertConfig, String?>? = null

    @Volatile
    private var cachedKeywordMatcher: KeywordAlertMatcher? = null

    /** Returns a cached, precompiled [KeywordAlertMatcher] for the active config and avatar name. */
    fun currentKeywordMatcher(): KeywordAlertMatcher {
        val cfg = keywordAlertConfig.value
        val avatarName = session.selfName
        val key = cfg to avatarName
        val existing = cachedKeywordMatcher
        if (existing != null && cachedKeywordMatcherKey == key) {
            return existing
        }
        val compiled = KeywordAlertMatcher.compile(cfg, avatarName)
        cachedKeywordMatcherKey = key
        cachedKeywordMatcher = compiled
        return compiled
    }

    /** Optional auto-send after voice dictation completes in WorldChatBar (default off). */
    val autoSendDictatedChat = MutableStateFlow(prefs.autoSendDictatedChat)

    /** Play avatar typing animation (`ANIM_AGENT_TYPE` or client AO `TYPING` slot) while typing in local chat (default on). */
    val playTypingAnimation = MutableStateFlow(prefs.playTypingAnimation)

    /** Broadcast local chat `START_TYPING` / `STOP_TYPING` indicators to nearby residents (default on). */
    val sendLocalTypingIndicators = MutableStateFlow(prefs.sendLocalTypingIndicators)

    /** Send 1-to-1 IM `TYPING_START` / `TYPING_STOP` notifications to the other resident (default on). */
    val sendImTypingIndicators = MutableStateFlow(prefs.sendImTypingIndicators)

    /** Firestorm-compatible bare chat bar command line toggle (default on). */
    val chatBarCommandLineEnabled = MutableStateFlow(prefs.chatBarCommandLineEnabled)

    /** Firestorm-compatible MU* pose expansion (`:` / `:'` -> `/me `) toggle (default on). */
    val chatAllowMuPose = MutableStateFlow(prefs.chatAllowMuPose)

    /** Firestorm-compatible OOC delimiter auto-closing (`((` -> `))`, `[[` -> `]]`) toggle (default on). */
    val chatAutoCloseOoc = MutableStateFlow(prefs.chatAutoCloseOoc)

    /** Firestorm-compatible 1,023-byte UTF-8 outbound message splitting toggle (default on). */
    val chatAutoSplitLongMessages = MutableStateFlow(prefs.chatAutoSplitLongMessages)

    /** Firestorm-compatible live chat auto-replace toggle (default off). */
    val chatAutoReplaceEnabled = MutableStateFlow(prefs.chatAutoReplaceEnabled)

    /** Priority-ordered chat auto-replace lists (index 0 has highest priority). */
    val chatAutoReplaceLists = MutableStateFlow(prefs.loadChatAutoReplaceLists())

    /** Persisted recently used emoji shortcodes (most recent first, capped at [Prefs.MAX_RECENT_EMOJIS]). */
    val recentEmojiShortcodes = MutableStateFlow(prefs.loadChatRecentEmojis())

    val incomingVoiceCallRingtoneUri = MutableStateFlow(
        normalizeNotificationToneUri(
            toneUri = prefs.incomingVoiceCallRingtoneUri,
            systemDefaultUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)?.toString()
            }.getOrNull(),
        ),
    )

    val incomingVoiceCallChannelRevision = MutableStateFlow(prefs.incomingVoiceCallChannelRevision)

    val missedVoiceCallToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.missedVoiceCallToneUri),
    )

    val missedVoiceCallChannelRevision = MutableStateFlow(prefs.missedVoiceCallChannelRevision)

    val appUpdatesToneUri = MutableStateFlow(
        normalizeNotificationToneUri(prefs.appUpdatesToneUri),
    )

    val appUpdatesChannelRevision = MutableStateFlow(prefs.appUpdatesChannelRevision)

    fun syncNotificationChannelRevision(
        channel: BackgroundNotificationChannel,
        revision: Int,
    ) {
        val normalized = revision.coerceAtLeast(1)
        notificationChannelRevisions.update { current ->
            if (current[channel] == normalized) current else current + (channel to normalized)
        }
    }

    fun syncIncomingVoiceCallChannelRevision(revision: Int) {
        incomingVoiceCallChannelRevision.value = revision.coerceAtLeast(
            VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION,
        )
    }

    fun syncMissedVoiceCallChannelRevision(revision: Int) {
        missedVoiceCallChannelRevision.value = revision.coerceAtLeast(
            VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION,
        )
    }

    fun syncAppUpdatesChannelRevision(revision: Int) {
        appUpdatesChannelRevision.value = revision.coerceAtLeast(
            UpdateNotifications.DEFAULT_CHANNEL_REVISION,
        )
    }

    /** Loops the user's configured ringtone for foreground incoming voice calls while ducking parcel media. */
    val incomingCallRingtone = IncomingCallRingtoneController(
        context = app,
        audioFocusCoordinator = audioFocusCoordinator,
        policyGate = systemAudioPolicyGate,
        ringtoneUriProvider = { incomingVoiceCallRingtoneUri.value },
        scope = scope,
    )

    /** True while the foreground incoming-call ringtone is actively playing. */
    val isIncomingCallRinging: StateFlow<Boolean> = incomingCallRingtone.isRinging

    /** True when WebRTC voice is connecting/connected, Telecom voice is active, or an incoming call ringtone/focus is active. */
    fun isVoiceOrRingingActive(): Boolean {
        val vs = session.voice.state.value
        return vs == VoiceSessionState.CONNECTING ||
            vs == VoiceSessionState.CONNECTED ||
            voiceTelecomCoordinator.hasActiveTelecomCall.value ||
            incomingCallRingtone.isRinging.value ||
            audioFocusCoordinator.isRingtoneFocusActive
    }

    /** Host-owned notification tone preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    val notificationTonePreview = NotificationTonePreviewController(
        context = app,
        scope = scope,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
    )

    /** Previews the configured notification tone for [channel] under OS policy and focus arbitration. */
    fun previewNotificationTone(channel: BackgroundNotificationChannel): Boolean = notificationTonePreview.preview(notificationToneUris.value[channel])

    /** Previews the configured incoming voice call ringtone under OS policy and focus arbitration. */
    fun previewIncomingVoiceCallRingtone(): Boolean = notificationTonePreview.preview(
        uriString = incomingVoiceCallRingtoneUri.value,
        ringtoneType = android.media.RingtoneManager.TYPE_RINGTONE,
    )

    /** Previews the configured missed voice call notification tone under OS policy and focus arbitration. */
    fun previewMissedVoiceCallTone(): Boolean = notificationTonePreview.preview(missedVoiceCallToneUri.value)

    /** Previews the configured app updates notification tone under OS policy and focus arbitration. */
    fun previewAppUpdatesTone(): Boolean = notificationTonePreview.preview(appUpdatesToneUri.value)

    /** Stops any active notification tone preview and releases its transient focus lease. */
    fun stopNotificationTonePreview() = notificationTonePreview.stop()

    /** Host-owned local inventory sound preview controller enforcing OS policy, voice/ringing suppression, and audio focus. */
    val inventorySoundPreview = InventorySoundPreviewController(
        sounds = sounds,
        stagedDirProvider = { soundController.currentCacheDirectory() },
        scope = scope,
        settings = audioSettings,
        policyGate = systemAudioPolicyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = { appInForeground.value },
        isVoiceOrRingingActive = ::isVoiceOrRingingActive,
    )

    private val silencedIncomingCallId = MutableStateFlow<String?>(null)

    /**
     * True from a background Telecom `onAnswer` until the answered call connects
     * or ends. While set, voice/media syncs keep requesting background microphone
     * promotion instead of demoting it on stale IDLE snapshots taken while
     * credential resolution is still in flight.
     */
    @Volatile
    private var backgroundTelecomPromotionPending = false

    /** True once the Telecom-answer accept attempt has finished (see above). */
    @Volatile
    private var backgroundTelecomPromotionAcceptCompleted = false

    @Volatile
    private var backgroundTelecomPromotionLabel: String? = null

    private fun clearBackgroundTelecomPromotion() {
        backgroundTelecomPromotionPending = false
        backgroundTelecomPromotionAcceptCompleted = false
        backgroundTelecomPromotionLabel = null
    }

    private fun isLiveVoiceSession(
        voiceState: VoiceSessionState,
        voiceContinuityActive: Boolean,
    ): Boolean = voiceState == VoiceSessionState.CONNECTING ||
        voiceState == VoiceSessionState.CONNECTED ||
        voiceContinuityActive

    val notificationToneUris = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            normalizeNotificationToneUri(prefs.notificationToneUri(ch.channelId))
        },
    )

    val notificationChannelRevisions = MutableStateFlow(
        BackgroundNotificationChannel.entries.associateWith { ch ->
            prefs.notificationChannelRevision(ch.channelId)
        },
    )

    val dndOverrideLostChannelIds = MutableStateFlow(prefs.dndOverrideLostChannelIds())

    private val _notificationPermissionVersion = MutableStateFlow(0)
    private val parcelAudioLocaleRefresh = MutableStateFlow(0)

    /** Increments whenever an in-app POST_NOTIFICATIONS prompt completes so Settings refreshes immediately. */
    val notificationPermissionVersion: StateFlow<Int> = _notificationPermissionVersion.asStateFlow()

    fun hasRequestedNotificationPermission(): Boolean = prefs.notificationPermissionRequested

    fun markNotificationPermissionRequested() {
        prefs.notificationPermissionRequested = true
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        prefs.notificationPermissionRequested = true
        _notificationPermissionVersion.value += 1
        if (granted) {
            enqueueToneRotation(CHANNEL_REGISTRATION_QUEUE_KEY) {
                backgroundNotifications.ensureChannelsRegistered()
            }
        }
    }

    fun hasRequestedMicrophonePermission(): Boolean = prefs.microphonePermissionRequested

    fun markMicrophonePermissionRequested() {
        prefs.microphonePermissionRequested = true
    }

    fun hasRequestedCameraPermission(): Boolean = prefs.cameraPermissionRequested

    fun markCameraPermissionRequested() {
        prefs.cameraPermissionRequested = true
    }

    /** Hold a Wi-Fi lock while connected (`keep_wifi_on`, default on). */
    val keepWifiOn = MutableStateFlow(prefs.keepWifiOn)

    /** Android 17 Handoff (Continue On) toggle (`android_handoff_enabled`, default on). */
    val androidHandoffEnabled = MutableStateFlow(prefs.androidHandoffEnabled)

    /** Opt-in local-network session release during Android 17 Handoff (default off). */
    val localHandoffReleaseEnabled = MutableStateFlow(prefs.localHandoffReleaseEnabled)

    private val _pendingHandoffSession = MutableStateFlow<PendingHandoffSession?>(null)

    /** Incoming Android 17 Handoff context awaiting login completion on the receiving device. */
    val pendingHandoffSession: StateFlow<PendingHandoffSession?> = _pendingHandoffSession.asStateFlow()

    private val handoffServerLock = Any()
    private var activeLocalHandoffServer: LocalHandoffSourceServer? = null
    private val localHandoffCoordinator: LocalHandoffCoordinator by lazy {
        LocalHandoffCoordinator(discoverer = AndroidNsdHandoffDiscoverer(app))
    }

    /** Manages scoped Wi-Fi and bounded-timeout partial wake locks for session resilience. */
    val powerAndWifiLocks: PowerAndWifiLockManager = PowerAndWifiLockManager.create(app)

    private data class PrimaryKeepaliveInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    private data class KeepaliveSyncInputs(
        val state: ConnectionState,
        val agentPaused: Boolean,
        val online: Boolean,
        val autoReconnectState: AutoReconnectState,
        val inForeground: Boolean,
    )

    /** Drives bounded AlarmManager wakeup heartbeats while background-paused and online. */
    val backgroundKeepaliveScheduler: BackgroundKeepaliveScheduler = BackgroundKeepaliveScheduler(
        scope = scope,
        alarmBackend = AndroidBackgroundKeepaliveAlarmBackend(app),
        connectionStateProvider = {
            resolveEffectiveKeepaliveConnectionState(
                primaryState = session.state.value,
                companionState = companionSessionManager.effectiveConnectionState(),
            )
        },
        isAgentPausedProvider = {
            resolveKeepaliveAgentPaused(
                primaryState = session.state.value,
                primaryAgentPaused = session.isAgentPaused.value,
                companionState = companionSessionManager.effectiveConnectionState(),
                companionsAllPaused = companionSessionManager.areAllConnectedSessionsPaused(),
            )
        },
        isOnlineProvider = { networkMonitor.isOnline.value },
        autoReconnectStateProvider = {
            resolveEffectiveAutoReconnectState(
                primaryState = autoReconnectController.state.value,
                companionState = companionSessionManager.companionAutoReconnectState.value,
            )
        },
        isInForegroundProvider = { session.inForeground.value },
        withWakeLock = { reason, timeoutMs, block ->
            powerAndWifiLocks.withWakeLock(reason, timeoutMs) {
                block()
            }
        },
        onHeartbeat = {
            coroutineScope {
                val primaryState = session.state.value
                if (primaryState != ConnectionState.DISCONNECTED && primaryState != ConnectionState.LOGGING_OUT) {
                    val _ = launch {
                        try {
                            session.onBackgroundHeartbeatAndFlush(timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Isolate primary heartbeat failures so companion heartbeats still flush.
                        }
                    }
                }
                val _ = launch {
                    companionSessionManager.onBackgroundHeartbeatAndFlush(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
            }
        },
        wakeAutoReconnect = {
            coroutineScope {
                val _ = launch {
                    val _ = autoReconnectController.wakeScheduledBackoffAndAwait(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
                val _ = launch {
                    val _ = companionSessionManager.wakeScheduledAutoReconnectsAndAwait(
                        timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                    )
                }
            }
        },
        onPauseTransitionDue = {
            session.completePendingBackgroundPause()
            companionSessionManager.completePendingBackgroundPauseForAll()
        },
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
    )

    /** Live exact-alarm capability and armed scheduling mode for background keepalives. */
    val backgroundKeepaliveExactAlarmState: StateFlow<BackgroundKeepaliveExactAlarmState>
        get() = backgroundKeepaliveScheduler.exactAlarmState

    fun onBackgroundKeepaliveAlarmTriggered(onComplete: () -> Unit = {}) {
        backgroundKeepaliveScheduler.onAlarmTriggered(onComplete)
    }

    fun syncBackgroundKeepalive() {
        backgroundKeepaliveScheduler.sync()
    }

    fun cancelBackgroundKeepalive() {
        backgroundKeepaliveScheduler.cancel()
    }

    /** Shared host-managed monitor for display refresh rate, OS Battery Saver, and thermal throttling. */
    val displayPowerMonitor: DevicePowerDisplayMonitor = DevicePowerDisplayMonitor(app).apply {
        updateAppBatterySaver(prefs.batterySaverEnabled)
    }

    private val _externalPresentationState = MutableStateFlow(
        ExternalPresentationState(availableDisplays = displayPowerMonitor.externalDisplays.value),
    )

    /** Live dual-display Presentation Theater Mode state observed by MainActivity and WorldScreen. */
    val externalPresentationState: StateFlow<ExternalPresentationState> = _externalPresentationState.asStateFlow()

    private val _activeWorldRenderEngine = MutableStateFlow<WorldRenderEngine?>(null)

    /** Active 3D [WorldRenderEngine] currently mounted by WorldScreen, or null when unmounted. */
    val activeWorldRenderEngine: StateFlow<WorldRenderEngine?> = _activeWorldRenderEngine.asStateFlow()

    private val _selfAvatarComplexity = MutableStateFlow<AvatarComplexityReport?>(null)

    /**
     * Live evaluated Avatar Rendering Cost (ARC) report for the local resident published by the
     * active 3D renderer (Filament or GLES), or null when no renderer is actively publishing.
     */
    val selfAvatarComplexity: StateFlow<AvatarComplexityReport?> = _selfAvatarComplexity.asStateFlow()

    private val _nearbyAvatarComplexity = MutableStateFlow<Map<UUID, AvatarComplexityReport>>(emptyMap())

    /**
     * Throttled read-only snapshot of evaluated Avatar Rendering Cost (ARC) reports for nearby
     * avatars published by the active 3D renderer (Filament or GLES), keyed by avatar UUID.
     */
    val nearbyAvatarComplexity: StateFlow<Map<UUID, AvatarComplexityReport>> = _nearbyAvatarComplexity.asStateFlow()

    private val _complexityXRayEnabled = MutableStateFlow(false)

    /** Live viewport Complexity X-Ray toggle showing ARC badges and one-tap triage over nearby avatars. */
    val complexityXRayEnabled: StateFlow<Boolean> = _complexityXRayEnabled.asStateFlow()

    fun setComplexityXRayEnabled(enabled: Boolean) {
        _complexityXRayEnabled.value = enabled
    }

    private val _objectBudgetXRayEnabled = MutableStateFlow(false)

    /** Live viewport 3D Parcel Budget X-Ray toggle showing color+numeric badges over parcel objects. */
    val objectBudgetXRayEnabled: StateFlow<Boolean> = _objectBudgetXRayEnabled.asStateFlow()

    fun setObjectBudgetXRayEnabled(enabled: Boolean) {
        _objectBudgetXRayEnabled.value = enabled
    }

    private val _objectBudgetMetric = MutableStateFlow(ParcelBudgetMetric.LAND_IMPACT)

    /** Active heatmap/ranking metric for Parcel Budget Inspector and 3D Budget X-Ray overlay. */
    val objectBudgetMetric: StateFlow<ParcelBudgetMetric> = _objectBudgetMetric.asStateFlow()

    fun setObjectBudgetMetric(metric: ParcelBudgetMetric) {
        _objectBudgetMetric.value = metric
    }

    fun cycleObjectBudgetMetric() {
        val entries = ParcelBudgetMetric.entries
        val nextIndex = (entries.indexOf(_objectBudgetMetric.value) + 1) % entries.size
        _objectBudgetMetric.value = entries[nextIndex]
    }

    private val _parcelLandResourcesReport = MutableStateFlow<LandResourcesReport?>(null)

    /** Latest fetched LandResourcesReport shared between Parcel Budget Inspector and 3D X-Ray badges. */
    val parcelLandResourcesReport: StateFlow<LandResourcesReport?> = _parcelLandResourcesReport.asStateFlow()

    fun updateParcelLandResourcesReport(report: LandResourcesReport?) {
        _parcelLandResourcesReport.value = report
    }

    private val _parcelBudgetFocusLocalId = MutableStateFlow<Long?>(null)

    /** Optional object localId highlighted when opening Parcel Budget Inspector from a 3D X-Ray badge. */
    val parcelBudgetFocusLocalId: StateFlow<Long?> = _parcelBudgetFocusLocalId.asStateFlow()

    fun setParcelBudgetFocusLocalId(localId: Long?) {
        _parcelBudgetFocusLocalId.value = localId
    }

    @Volatile
    var residentTextureBytesProvider: ((UUID) -> Long?)? = null

    /** Lock-free lookup of resident GPU texture bytes from the active renderer cache, if attached. */
    fun residentBytesForTexture(id: UUID): Long? = residentTextureBytesProvider?.invoke(id)

    fun updateSelfAvatarComplexity(report: AvatarComplexityReport?) {
        _selfAvatarComplexity.value = report
        if (tryOnSandboxController.session.value != null) {
            tryOnSandboxController.refreshDiff()
        }
    }

    fun updateNearbyAvatarComplexity(reports: Map<UUID, AvatarComplexityReport>) {
        _nearbyAvatarComplexity.value = reports
    }

    /**
     * Extracts only the [ObjectPropertiesInfo] entries belonging to the local avatar's currently
     * attached body and HUD objects from [allProperties]. Used to scope UI observation and
     * complexity evaluation so unrelated region object metadata flushes do not trigger work.
     */
    fun filterLocalAttachmentObjectProperties(
        allProperties: Map<UUID, ObjectPropertiesInfo> = session.objectProperties.value,
    ): Map<UUID, ObjectPropertiesInfo> {
        if (allProperties.isEmpty()) return emptyMap()
        val selfAvatar = session.selfId?.let { session.scene.findByFullId(it) } ?: return emptyMap()
        val bodyAttachments = session.scene.bodyAttachmentsOf(selfAvatar.localId)
        val hudAttachments = session.scene.wornHudCandidates(selfAvatar.localId)
        if (bodyAttachments.isEmpty() && hudAttachments.isEmpty()) return emptyMap()
        val filtered = LinkedHashMap<UUID, ObjectPropertiesInfo>(bodyAttachments.size + hudAttachments.size)
        for (obj in bodyAttachments) {
            val fullId = obj.fullId ?: continue
            allProperties[fullId]?.let { filtered[fullId] = it }
        }
        for (obj in hudAttachments) {
            val fullId = obj.fullId ?: continue
            allProperties[fullId]?.let { filtered[fullId] = it }
        }
        return filtered
    }

    /**
     * Scoped flow of [ObjectPropertiesInfo] containing only entries for the local avatar's live
     * body and HUD attachments. Emits only when the local avatar's attachments or their metadata
     * actually change, ignoring unrelated region object metadata flushes.
     */
    val localAttachmentObjectProperties: Flow<Map<UUID, ObjectPropertiesInfo>> by lazy {
        combine(
            session.scene.selfAttachmentRevision,
            session.objectProperties,
        ) { _, allProps ->
            filterLocalAttachmentObjectProperties(allProps)
        }.distinctUntilChanged()
    }

    /**
     * Resolves the local resident's [AvatarComplexityReport], preferring the live renderer report
     * when it matches the current scene's body attachments and falling back to evaluating
     * [AvatarComplexity.evaluate] directly against `session.scene` (using any cached decoded mesh
     * triangle counts from [meshes]) when no 3D renderer is actively publishing or when attachments
     * changed while the 3D view was paused.
     */
    fun resolveSelfAvatarComplexity(
        rendererReport: AvatarComplexityReport? = _selfAvatarComplexity.value,
        localAttachmentProps: Map<UUID, ObjectPropertiesInfo>? = null,
    ): AvatarComplexityReport? {
        val selfId = session.selfId
        val selfAvatar = selfId?.let { session.scene.findByFullId(it) }
        if (selfAvatar == null) {
            return rendererReport
        }
        val bodyAttachments = session.scene.bodyAttachmentsOf(selfAvatar.localId)
        if (rendererReport != null &&
            rendererReport.localId == selfAvatar.localId &&
            rendererReport.attachmentCount == bodyAttachments.size
        ) {
            return rendererReport
        }
        val resolvedProps = localAttachmentProps ?: filterLocalAttachmentObjectProperties()
        return AvatarComplexity.evaluate(
            avatar = selfAvatar,
            bodyAttachments = bodyAttachments,
            triangleLookup = { obj ->
                val sculpt = obj.sculpt
                if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                    meshes.peekTriangleCount(sculpt.assetId) ?: AvatarComplexity.defaultTriangleEstimate(obj)
                } else {
                    AvatarComplexity.defaultTriangleEstimate(obj)
                }
            },
            maxComplexity = maxAvatarComplexity.value,
            isSelf = true,
            nameLookup = { obj ->
                obj.fullId?.let { resolvedProps[it]?.name }
                    ?: session.objectPropertiesFor(obj.localId, obj.fullId)?.name
            },
        )
    }

    fun registerActiveWorldRenderEngine(engine: WorldRenderEngine?) {
        val previous = _activeWorldRenderEngine.value
        if (previous != null && previous !== engine) {
            previous.onSelfComplexityUpdated = null
            previous.onNearbyComplexityUpdated = null
        }
        engine?.pocketModeEnabled = _pocketModeEnabled.value
        _activeWorldRenderEngine.value = engine
        if (engine != null) {
            engine.onSelfComplexityUpdated = ::updateSelfAvatarComplexity
            _selfAvatarComplexity.value = engine.selfComplexityReport()
            engine.onNearbyComplexityUpdated = ::updateNearbyAvatarComplexity
            @Suppress("USELESS_ELVIS")
            _nearbyAvatarComplexity.value = engine.nearbyComplexityReports() ?: emptyMap()
        } else {
            _selfAvatarComplexity.value = null
            _nearbyAvatarComplexity.value = emptyMap()
        }
        if (engine == null || !engine.supportsExternalPresentationDisplay) {
            _externalPresentationState.update { current ->
                if (current.theaterModeEnabled) {
                    ExternalPresentationPolicy.setTheaterModeEnabled(current, enabled = false)
                } else {
                    current
                }
            }
        }
    }

    fun unregisterActiveWorldRenderEngine(engine: WorldRenderEngine) {
        if (_activeWorldRenderEngine.value === engine) {
            registerActiveWorldRenderEngine(null)
        }
    }

    fun setTheaterModeEnabled(
        enabled: Boolean,
        displayId: Int? = null,
    ) {
        if (enabled) {
            val fresh = displayPowerMonitor.refreshExternalDisplays()
            _externalPresentationState.update { current ->
                val synced = ExternalPresentationPolicy.onAvailableDisplaysChanged(current, fresh)
                ExternalPresentationPolicy.setTheaterModeEnabled(synced, enabled = true, preferredDisplayId = displayId)
            }
        } else {
            _externalPresentationState.update { current ->
                ExternalPresentationPolicy.setTheaterModeEnabled(current, enabled = false)
            }
        }
    }

    fun toggleTheaterMode() {
        val current = _externalPresentationState.value
        setTheaterModeEnabled(enabled = !current.theaterModeEnabled)
    }

    fun setExternalDisplayShowWornHuds(show: Boolean) {
        _externalPresentationState.update { current ->
            if (current.showWornHudsOnExternalDisplay == show) {
                current
            } else {
                current.copy(showWornHudsOnExternalDisplay = show)
            }
        }
    }

    fun toggleExternalDisplayShowWornHuds() {
        setExternalDisplayShowWornHuds(!_externalPresentationState.value.showWornHudsOnExternalDisplay)
    }

    fun selectExternalPresentationDisplay(displayId: Int) {
        setTheaterModeEnabled(enabled = true, displayId = displayId)
    }

    fun updateExternalPresentationSurfaceReady(
        ready: Boolean,
        widthPx: Int = 0,
        heightPx: Int = 0,
    ) {
        _externalPresentationState.update { current ->
            ExternalPresentationPolicy.onSurfaceReadyChanged(current, ready, widthPx, heightPx)
        }
    }

    fun onExternalPresentationDismissed(displayId: Int? = null) {
        _externalPresentationState.update { current ->
            ExternalPresentationPolicy.onPresentationDismissed(current, displayId)
        }
    }

    /** Counted UI Activity tracker decoupling session persistence from Activity lifecycles. */
    val lifecycleTracker: SessionLifecycleTracker = SessionLifecycleTracker(
        onTransition = { visible -> onAppForegroundChanged(visible) },
        onUiAudioSurfaceTransition = { active -> onUiAudioSurfaceChanged(active) },
    )
    val visibleActivityCount: StateFlow<Int> = lifecycleTracker.visibleActivityCount

    /** True while at least one UI Activity is started; message notifications post only when false. */
    val appInForeground: StateFlow<Boolean> = lifecycleTracker.appInForeground

    /** True while either full-viewer foreground or at least one floating bubble window is active. */
    val uiAudioSurfaceActive: StateFlow<Boolean> = lifecycleTracker.uiAudioSurfaceActive

    private val autoReconnectController = AutoReconnectController(
        scope = scope,
        networkMonitor = networkMonitor,
        maxAttempts = ReconnectBackoff.MAX_ATTEMPTS,
        baseDelayMs = ReconnectBackoff.BASE_DELAY_MS,
        maxDelayMs = ReconnectBackoff.MAX_DELAY_MS,
        delayCalculator = { attempt -> ReconnectBackoff.computeDelayMs(attempt - 1) },
    )

    /** Observable bounded exponential-backoff auto-reconnect state for UI banners and ViewerService. */
    val autoReconnectState: StateFlow<AutoReconnectState> = autoReconnectController.state

    /** Channel-separated, InboxStyle background notification manager with deep-link routing. */
    val backgroundNotifications = BackgroundNotificationManager(
        context = app,
        session = session,
        scope = scope,
        appInForeground = appInForeground,
        notifyPrivateIm = notifyPrivateIm,
        notifyGroupChat = notifyGroupChat,
        notifyLocalChat = notifyLocalChat,
        notifyInventoryOffers = notifyInventoryOffers,
        notifyWorldAlerts = notifyWorldAlerts,
        channelConfigProvider = { channel ->
            BackgroundNotificationChannelConfig(
                revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                toneUri = notificationToneUris.value[channel],
            )
        },
        notifyChatBubbles = notifyChatBubbles,
        notifyRadarAlerts = notifyRadarAlerts,
        keywordMatcherProvider = ::currentKeywordMatcher,
        sessionScopeProvider = ::activeDirectReplySessionScope,
        isRadarImportanceMigrated = { prefs.notifyRadarImportanceMigrated },
        markRadarImportanceMigrated = { prefs.notifyRadarImportanceMigrated = true },
        onChannelRevisionUpdated = { channel, nextRevision ->
            prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
            notificationChannelRevisions.update { it + (channel to nextRevision) }
        },
        onDndOverrideLost = ::recordDndOverrideLostChannelIds,
        isGroupMuted = { isGroupMuted(it) },
        ioDispatcher = notificationIoDispatcher,
        ioDispatcherProvider = { notificationIoDispatcher },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        canShowNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        canSendIm = { targetId -> !rlvaEnabled.value || session.rlva.canSendIm(targetId) },
        canShowLocation = { !rlvaEnabled.value || session.rlva.canShowLocation() },
        beforeInitialChannelRegistration = ::reconcilePendingNotificationChannelsOnStartup,
        notifyVipFriendIm = notifyVipFriendIm,
        isVipFriend = { it in vipFriendIds.value },
        companionFilterPolicy = companionAlertFilterPolicy,
    )

    /** Syncs Android OS Do Not Disturb state to Second Life Busy presence when opted in. */
    val dndPresenceSyncController = DndPresenceSyncController(
        scope = scope,
        osDndActive = systemAudioPolicyGate.isDoNotDisturbActive,
        syncEnabled = syncAndroidDndToBusy,
        currentStatus = { session.presenceConfig.value.status },
        isAutoAwayActive = { session.autoAwayActive.value },
        onApplyOsDndPresence = { status -> session.setPresenceFromOsDnd(status) },
        isSessionConnected = session.state.map { it == ConnectionState.CONNECTED },
    )

    /** In-memory per-thread chat drafts preserved across tabs, threads, rotations, and reconnects. */
    val chatDrafts = ChatDraftStore()

    /** Foreground quick-reply toasts for live IM/group/conference arrivals. */
    val quickReplyToasts = QuickReplyToastController(draftStore = chatDrafts)

    /**
     * Conversation key (`im:`/`group:`/`conference:`) of the thread open
     * in ChatScreen, reported by the chat surface; arrivals for it never
     * pop a quick-reply toast over the thread being read.
     */
    val quickReplyOpenConversationKey = MutableStateFlow<String?>(null)

    private val quickReplyWiring = QuickReplyToastWiring(
        scope = scope,
        controller = quickReplyToasts,
        chat = session.chat,
        groupChat = session.groupChat,
        conferenceChat = session.conferenceChat,
        connectionState = session.state,
        fallbacksProvider = {
            val localized = LocalizedContextProvider.wrap(app)
            QuickReplyToastFallbacks(
                resident = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT)),
                group = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_GROUP)),
                conference = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE)),
                member = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_MEMBER)),
            )
        },
        selfIdProvider = { session.selfId },
        appInForeground = { appInForeground.value },
        doNotDisturb = { session.doNotDisturb.value },
        notificationsEnabled = { kind ->
            when (kind) {
                QuickReplyToastKind.GROUP_IM -> notifyGroupChat.value

                QuickReplyToastKind.PRIVATE_IM,
                QuickReplyToastKind.CONFERENCE_IM,
                -> notifyPrivateIm.value
            }
        },
        mutedIds = { session.mutedIds.value },
        isGroupMuted = { isGroupMuted(it) },
        openConversationKey = { quickReplyOpenConversationKey.value },
        openBubbleConversationKeys = { backgroundNotifications.openBubbleConversationKeys() },
        isPrivacyShieldActive = { privacyShieldState.value.isActive },
        canShowNames = { !rlvaEnabled.value || session.rlva.canShowNames() },
        groupNameProvider = { gid ->
            session.groups.value.firstOrNull { it.id == gid }?.name.orEmpty()
        },
        conferenceTitleProvider = { sid ->
            session.conferenceSessions.value[sid]?.title.orEmpty()
        },
        draftStore = chatDrafts,
    ).also { it.start() }

    /** ChatScreen reports its open thread here; null when none is open. */
    fun setQuickReplyOpenConversation(conversationKey: String?) {
        quickReplyOpenConversationKey.value = conversationKey
    }

    /** Controls visibility of the Alt Monitor bottom sheet. */
    val altMonitorSheetOpen = MutableStateFlow(false)

    /** Currently selected companion alt account scope inside the Alt Monitor bottom sheet. */
    val selectedCompanionAccountScope = MutableStateFlow<String?>(null)

    private fun companionHttpClientsFor(
        grid: Grid,
        gridPolicy: EndpointPolicy,
    ): Pair<Http, Http> {
        if (httpOverride != null || grid.key.equals(activeGrid.value.key, ignoreCase = true)) {
            return capabilityHttp to eventQueueHttp
        }
        val companionCapabilityHttp = OkHttpViewerHttp(
            endpointPolicy = gridPolicy,
            maxRequestsPerHost = CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED,
            maxRequests = CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED,
            connectionPool = sharedHttpConnectionPool,
        )
        val companionEventQueueHttp = OkHttpViewerHttp(
            endpointPolicy = gridPolicy,
            maxRequestsPerHost = EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST,
            maxRequests = EVENT_QUEUE_HTTP_MAX_REQUESTS,
            connectionPool = sharedHttpConnectionPool,
        )
        return companionCapabilityHttp to companionEventQueueHttp
    }

    /** Manages up to two concurrent headless companion alt sessions alongside the primary 3D [session]. */
    val companionSessionManager: CompanionSessionManager = CompanionSessionManager(
        parentScope = scope,
        activePrimaryAccountScope = ::activeAccountKey,
        endpointPolicyForGrid = ::endpointPolicyForGrid,
        sessionFactory = { grid, _, gridPolicy, sessionScope ->
            val (compCapHttp, compEqHttp) = companionHttpClientsFor(grid, gridPolicy)
            CompanionSessionManager.createHeadlessCompanionSession(
                http = compCapHttp,
                eventQueueHttp = compEqHttp,
                scope = sessionScope,
                endpointPolicy = gridPolicy,
                networkMonitor = networkMonitor,
                monotonicClock = SystemClock::elapsedRealtime,
                isGroupMuted = { groupId ->
                    companionAlertFilterPolicy.isGroupMutedForGrid(
                        gridScope = prefs.resolveGridScope(grid.key),
                        groupId = groupId,
                    )
                },
            )
        },
        loginAction = { grid, profile, password, mfaHash, gridPolicy ->
            val (compCapHttp, _) = companionHttpClientsFor(grid, gridPolicy)
            val req = LoginRequest(
                grid = grid,
                username = profile.residentName,
                password = password,
                start = profile.startLocation.ifBlank { "last" },
                mfaToken = "",
                mfaHash = mfaHash,
                deviceId = prefs.deviceId,
                platformVersion = "Android ${Build.VERSION.RELEASE}",
                viewerVersion = AppVersion.read(app).versionName,
                tosAccepted = true,
                criticalRead = true,
            )
            val result = LoginClient.login(compCapHttp, req, endpointPolicy = gridPolicy)
            result.mfaHash?.let { prefs.saveMfaHash(grid.key, profile.residentName, it) }
            result
        },
        listener = object : CompanionEventListener {
            override fun onCompanionSessionDetached(accountScope: String) {
                companionAlertFilterPolicy.evictAccount(accountScope)
                backgroundNotifications.clearCompanionNotifications(accountScope)
                if (selectedCompanionAccountScope.value == accountScope) {
                    selectedCompanionAccountScope.value = companionSessionManager.companionAlts.value
                        .firstOrNull { it.accountScope != accountScope }
                        ?.accountScope
                }
            }

            override fun onCompanionStateChanged(activeCount: Int) {
                syncPowerWifiLock()
                syncBackgroundKeepalive()
                val hasActiveOrRetrying = activeCount > 0 ||
                    companionSessionManager.hasActiveAutoReconnect() ||
                    session.state.value != ConnectionState.DISCONNECTED ||
                    isAutoReconnectActive()
                if (hasActiveOrRetrying) {
                    connectivityObserver?.start()
                    syncForegroundService()
                } else if (ViewerService.isRunning && !ViewerService.stopPending) {
                    stopViewerService()
                }
            }

            override fun onCompanionReconnectStopped(
                accountScope: String,
                residentName: String,
                reason: CompanionDisconnectReason,
                detail: String?,
            ) {
                bugReporter.recordBreadcrumb(
                    "companion",
                    "Companion auto-reconnect stopped ($reason) for $accountScope",
                )
                backgroundNotifications.onCompanionDisconnectAlert(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    reason = reason,
                    detail = detail,
                )
            }

            override fun onCompanionIncomingIm(
                accountScope: String,
                residentName: String,
                entry: ChatEntry,
            ) {
                foregroundAlertRouter.onCompanionIncomingIm(accountScope, entry)
                backgroundNotifications.onCompanionIncomingIm(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    entry = entry,
                )
            }

            override fun onCompanionPaymentNotice(
                accountScope: String,
                residentName: String,
                notice: PaymentNotice,
            ) {
                foregroundAlertRouter.onCompanionPaymentNotice(accountScope, notice)
                backgroundNotifications.onCompanionPaymentNotice(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    notice = notice,
                )
            }

            override fun onCompanionInventoryOffer(
                accountScope: String,
                residentName: String,
                offer: PendingOffer.InventoryOffer,
                timestampMs: Long,
            ) {
                foregroundAlertRouter.onCompanionInventoryOffer(accountScope, offer)
                backgroundNotifications.onCompanionInventoryOffer(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    offer = offer,
                    timestampMs = timestampMs,
                )
            }

            override fun onCompanionGroupNotice(
                accountScope: String,
                residentName: String,
                notice: GroupNotice,
            ) {
                foregroundAlertRouter.onCompanionGroupNotice(accountScope, notice)
                backgroundNotifications.onCompanionGroupNotice(
                    accountScope = accountScope,
                    companionResidentName = residentName,
                    notice = notice,
                )
            }
        },
        isAltActivelyViewed = { scopeKey ->
            appInForeground.value &&
                altMonitorSheetOpen.value &&
                selectedCompanionAccountScope.value == scopeKey
        },
        maxCompanionSessionsProvider = { DeviceTierDefaults.forTier(deviceTier).maxCompanionSessions },
        deviceTierProvider = { deviceTier },
        networkMonitor = networkMonitor,
        autoReconnectEnabledProvider = { autoReconnect.value },
        credentialsProvider = { profile ->
            val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
            CompanionReconnectCredentials(
                grid = targetGrid,
                password = prefs.savedPassword(profile.gridKey, profile.residentName),
                mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName),
                tosAccepted = prefs.tosAccepted(targetGrid.key),
            )
        },
        withWakeLock = { reason, block ->
            powerAndWifiLocks.withWakeLock(reason) {
                block()
            }
        },
    ).also { companionSessionManagerRef = it }

    /** Observable list of active or connecting headless companion alts. */
    val companionAlts: StateFlow<List<CompanionAltState>> = companionSessionManager.companionAlts

    /**
     * Sends a quick reply from a toast, checking target presence, connection state,
     * and active RLVa `@sendim` restrictions. Clears the shared [chatDrafts] entry
     * only when the reply is handed to the session.
     */
    fun sendQuickReply(item: QuickReplyToastItem, text: String): QuickReplySendResult {
        val result = evaluateQuickReplySend(
            item = item,
            text = text,
            connectionState = session.state.value,
            rlvaEnabled = rlvaEnabled.value,
            canSendIm = { targetId -> session.rlva.canSendIm(targetId) },
            dispatch = { kind, targetId, cleanText, peerName ->
                when (kind) {
                    QuickReplyToastKind.PRIVATE_IM -> session.sendInstantMessage(
                        toId = targetId,
                        text = cleanText,
                        peerName = peerName,
                    )

                    QuickReplyToastKind.GROUP_IM -> session.sendGroupChat(
                        groupId = targetId,
                        text = cleanText,
                    )

                    QuickReplyToastKind.CONFERENCE_IM -> session.sendConferenceChat(
                        targetId,
                        cleanText,
                    )
                }
            },
        )
        if (result == QuickReplySendResult.Sent) {
            item.draftKey()?.let(chatDrafts::clear)
        }
        return result
    }

    /** Opens the full conversation behind a toast and dismisses it while keeping any draft in [chatDrafts]. */
    fun openQuickReply(item: QuickReplyToastItem) {
        val targetId = item.replyTargetId ?: return
        if (item.draft.isNotBlank()) {
            item.draftKey()?.let { key -> chatDrafts.setDraft(key, item.draft) }
        }
        when (item.kind) {
            QuickReplyToastKind.PRIVATE_IM -> {
                imTarget.value = targetId to item.title
                backgroundNotifications.clearPrivateIm(targetId)
            }

            QuickReplyToastKind.GROUP_IM -> {
                groupTarget.value = targetId to item.title
                backgroundNotifications.clearGroupChat(targetId)
            }

            QuickReplyToastKind.CONFERENCE_IM -> {
                conferenceTarget.value = targetId to item.title
                backgroundNotifications.clearConferenceChat(targetId)
            }
        }
        val _ = quickReplyToasts.dismiss(item.coalesceKey)
    }

    /** Called from Activity.onStart() to keep foreground state and AgentPause/AgentResume in sync. */
    fun onActivityStarted() {
        lifecycleTracker.onActivityStarted()
        if (
            backgroundTelecomPromotionPending ||
            isLiveVoiceSession(
                voiceState = session.voice.state.value,
                voiceContinuityActive = session.voice.voiceContinuityActive.value,
            )
        ) {
            val _ = syncVoiceAndMediaForegroundService(
                foregroundEligible = true,
                startIfNotRunning = false,
            )
        }
    }

    /** Called from Activity.onStop() to start the ~10s AgentPause debounce once no UI is visible. */
    fun onActivityStopped() {
        worldHaptics.cancelAll()
        lifecycleTracker.onActivityStopped()
    }

    /** Called from BubbleChatActivity.onStart() to enable UI audio without waking 3D foreground state. */
    fun onBubbleWindowStarted(token: Any) = lifecycleTracker.onBubbleWindowStarted(token)

    /** Called from BubbleChatActivity.onStop() to release UI audio once no bubble or full viewer is active. */
    fun onBubbleWindowStopped(token: Any) = lifecycleTracker.onBubbleWindowStopped(token)

    /** Called from MainActivity.onPictureInPictureModeChanged() to sync PiP UI and AgentPause state. */
    fun setPictureInPictureMode(inPip: Boolean) {
        if (_isInPictureInPictureMode.value != inPip) {
            _isInPictureInPictureMode.value = inPip
            bugReporter.recordBreadcrumb(
                "lifecycle",
                if (inPip) "Entered Picture-in-Picture mode" else "Exited Picture-in-Picture mode",
            )
        }
        lifecycleTracker.setPictureInPicture(inPip)
        displayPowerMonitor.updatePictureInPictureMode(inPip)
    }

    fun effectiveConnectionState(): ConnectionState = resolveForegroundServiceConnectionState(
        connectionState = session.state.value,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectActive = isAutoReconnectActive(),
        companionState = companionSessionManager.effectiveConnectionState(),
    )

    fun isReconnectOrLoginActive(): Boolean {
        val state = session.state.value
        return state == ConnectionState.CONNECTING ||
            state == ConnectionState.RECONNECTING ||
            loginUi.value is LoginUi.Working ||
            isAutoReconnectActive() ||
            companionSessionManager.hasReconnectingOrConnectingSessions()
    }

    private fun syncPowerWifiLock(
        state: ConnectionState = session.state.value,
        keepWifi: Boolean = keepWifiOn.value,
        agentPaused: Boolean = session.isAgentPaused.value,
        voiceContinuityActive: Boolean = session.voice.voiceContinuityActive.value,
        loginInProgress: Boolean = loginUi.value is LoginUi.Working,
        autoReconnectActive: Boolean = isAutoReconnectActive(),
        companionState: ConnectionState = companionSessionManager.effectiveConnectionState(),
    ) {
        val sessionActive = isEffectiveSessionActive(
            connectionState = state,
            loginInProgress = loginInProgress,
            autoReconnectActive = autoReconnectActive,
            companionState = companionState,
        )
        val reconnectActive = state == ConnectionState.CONNECTING ||
            state == ConnectionState.RECONNECTING ||
            loginInProgress ||
            autoReconnectActive ||
            companionState == ConnectionState.CONNECTING ||
            companionState == ConnectionState.RECONNECTING
        powerAndWifiLocks.syncWifiLock(
            keepWifiOn = keepWifi,
            sessionActive = sessionActive,
            agentPaused = agentPaused,
            voiceContinuityActive = voiceContinuityActive,
            reconnectActive = reconnectActive,
        )
    }

    private fun cancelBackgroundWorldTeardown() {
        synchronized(backgroundWorldTeardownLock) {
            backgroundWorldTeardownJob?.cancel()
            backgroundWorldTeardownJob = null
            _backgroundWorldTeardownActive.value = false
        }
    }

    private fun scheduleBackgroundWorldTeardown() {
        synchronized(backgroundWorldTeardownLock) {
            backgroundWorldTeardownJob?.cancel()
            backgroundWorldTeardownJob = null
            if (appInForeground.value || keepWorldSceneInBackground.value || _pocketModeEnabled.value) {
                _backgroundWorldTeardownActive.value = false
                return
            }
            val graceMs = backgroundWorldTeardownGraceMs.coerceAtLeast(0L)
            backgroundWorldTeardownJob = scope.launch {
                if (graceMs > 0L) {
                    delay(graceMs)
                }
                val shouldTrimConstrained = synchronized(backgroundWorldTeardownLock) {
                    if (!appInForeground.value && !keepWorldSceneInBackground.value) {
                        _backgroundWorldTeardownActive.value = true
                        deviceTier == DeviceTier.CONSTRAINED
                    } else {
                        false
                    }
                }
                if (shouldTrimConstrained) {
                    trimMemory(MemoryTrimTier.AGGRESSIVE)
                }
            }
        }
    }

    private fun onAppForegroundChanged(inForeground: Boolean) {
        session.setAppForeground(inForeground)
        bugReporter.recordBreadcrumb("lifecycle", if (inForeground) "App entered foreground" else "App moved to background")
        session.setForeground(inForeground)
        syncPowerWifiLock()
        if (!inForeground) {
            multiHudPersistence.flushPending()
            val _ = scope.launch(Dispatchers.IO) {
                val _ = offlineOutboxStore.flushPendingPeers()
            }
            displayPowerMonitor.stop()
            soundController.cancelStereoPanTest()
            notificationTonePreview.stop()
            inventorySoundPreview.stop()
            scheduleBackgroundWorldTeardown()
        }
        if (inForeground) {
            syncPocketModeFromPrefs()
            clearForegroundServiceTimeoutState()
            cancelBackgroundWorldTeardown()
            displayPowerMonitor.start()
            backgroundNotifications.onAppForegrounded()
            if (updatesDelegate.isInitialized()) {
                updates.onAppForegrounded()
            }
            resumeConnectivityAndReconnectOnForegroundReturn(
                connectionState = effectiveConnectionState(),
                autoReconnectActive = isAutoReconnectActive() || companionSessionManager.hasActiveAutoReconnect(),
                refreshConnectivity = { connectivityObserver?.refreshNow() },
                wakeScheduledBackoff = {
                    autoReconnectController.wakeScheduledBackoff()
                    companionSessionManager.wakeScheduledAutoReconnects()
                },
            )
            val _ = syncVoiceAndMediaForegroundService(foregroundEligible = true)
        }
    }

    private fun currentVoiceServiceSyncSnapshot(): VoiceServiceSyncSnapshot {
        val pa = parcelAudio.state.value
        return VoiceServiceSyncSnapshot(
            voiceState = session.voice.state.value,
            voiceContinuityActive = session.voice.voiceContinuityActive.value,
            microphoneMuted = session.voice.microphoneMuted.value,
            voiceSpeakerOn = voiceEngine.audioRoutingState.value.isSpeakerActive,
            activeCallLabel = session.voice.activeCallLabel.value,
            musicName = pa.music.name,
            mediaActive = pa.isAnyStreamActive,
            mediaContinuityActive = pa.mediaContinuityActive,
            nowPlayingBanner = pa.nowPlayingBanner,
            masterMuted = audioSettings.value.masterMuted,
        )
    }

    private fun syncVoiceAndMediaForegroundService(
        snapshot: VoiceServiceSyncSnapshot = currentVoiceServiceSyncSnapshot(),
        foregroundEligible: Boolean = appInForeground.value,
        allowBackgroundMicrophonePromotion: Boolean = false,
        startIfNotRunning: Boolean = true,
    ): Job? {
        var syncJob: Job? = null
        val _ = reconcileForegroundServiceOnForegroundReturn(
            connectionState = session.state.value,
            serviceRunning = ViewerService.isRunning && !ViewerService.stopPending,
            loginInProgress = loginUi.value is LoginUi.Working,
            autoReconnectState = autoReconnectState.value,
            autoReconnectActive = isAutoReconnectActive(),
            companionState = companionSessionManager.effectiveConnectionState(),
            onStartService = if (startIfNotRunning && foregroundEligible) {
                { statusText ->
                    syncForegroundService(
                        statusOverride = statusText,
                        foregroundEligible = true,
                    )
                }
            } else {
                null
            },
            onSync = { statusText ->
                val voiceActive = snapshot.voiceState == VoiceSessionState.CONNECTED ||
                    snapshot.voiceState == VoiceSessionState.CONNECTING ||
                    snapshot.voiceContinuityActive
                val mediaActive = resolveForegroundServiceMediaActive(
                    mediaActive = snapshot.mediaActive,
                    mediaContinuityActive = snapshot.mediaContinuityActive,
                )
                syncJob = scope.launch(Dispatchers.Main.immediate) {
                    val _ = ViewerService.syncMediaAndVoice(
                        context = app,
                        statusText = statusText,
                        voiceActive = voiceActive,
                        voiceConnecting = snapshot.voiceState == VoiceSessionState.CONNECTING,
                        voiceMuted = snapshot.microphoneMuted,
                        voiceSpeakerOn = snapshot.voiceSpeakerOn,
                        voiceCallLabel = snapshot.activeCallLabel,
                        mediaActive = mediaActive,
                        nowPlaying = snapshot.nowPlayingBanner,
                        foregroundEligible = foregroundEligible,
                        allowBackgroundMicrophonePromotion = allowBackgroundMicrophonePromotion,
                        masterMuted = snapshot.masterMuted,
                        privacyPolicy = currentNotificationPrivacyPolicy(),
                    )
                }
            },
        )
        return syncJob
    }

    private fun isLindenSessionActiveOrReconnecting(): Boolean = isEffectiveSessionActive(
        connectionState = session.state.value,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectActive = isAutoReconnectActive(),
    )

    fun isPrimarySessionActiveOrReconnecting(): Boolean = isLindenSessionActiveOrReconnecting() ||
        worldSession.value != null

    fun isAnySessionActiveOrReconnecting(): Boolean = isPrimarySessionActiveOrReconnecting() ||
        companionSessionManager.hasActiveCompanionSessions() ||
        companionSessionManager.hasActiveAutoReconnect()

    private fun resolveActiveGrid(): Grid {
        if (worldSession.value != null) {
            activeWorldGrid?.let { return it }
        }
        return resolveActiveGridState(
            retainedGrid = retainedGrid,
            lindenSessionActiveOrReconnecting = isLindenSessionActiveOrReconnecting(),
            selectedGridKey = prefs.gridKey,
            customGrids = customGrids.value,
        )
    }
    private fun refreshActiveGrid() {
        _activeGrid.value = resolveActiveGrid()
    }

    /**
     * Centralized grid-activation coordinator. Persists [gridKey] to [prefs], resolves the
     * effective active grid via [resolveActiveGrid] (preserving `retainedGrid` or an active
     * local world session while connected), refreshes [_activeGrid] and grid-scoped preferences,
     * and switches disk/in-memory/WebView/sound caches under [gridCacheMutex] when disconnected.
     */
    fun selectActiveGrid(
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) {
        prefs.gridKey = gridKey
        syncActiveGridSelection(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
    }

    /**
     * Synchronizes [_activeGrid], [Prefs.activeGridCacheKey], grid-scoped preferences, and
     * (asynchronously under [gridCacheMutex]) disk caches to the current [resolveActiveGrid]
     * when disconnected.
     */
    fun syncActiveGridSelection(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) {
        val _ = syncActiveGridStateInMemory(
            clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
        )
        if (isPrimarySessionActiveOrReconnecting()) return
        trackGridCacheJob(
            scope.launch(Dispatchers.IO) {
                switchActiveGridCacheToResolvedLocked(
                    clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
                )
            },
        )
    }

    /**
     * Suspend variant of [selectActiveGrid] for coroutine callers that await completion of the
     * cache transition under [gridCacheMutex].
     */
    suspend fun activateGrid(
        gridKey: String? = null,
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) {
        if (gridKey != null) {
            prefs.gridKey = gridKey
        }
        val _ = syncActiveGridStateInMemory(
            clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
        )
        switchActiveGridCacheToResolvedLocked(
            clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
        )
    }

    /**
     * Synchronously resolves the effective active grid via [resolveActiveGrid], updates
     * [_activeGrid], and when disconnected updates [Prefs.activeGridCacheKey],
     * [activeGridDisplayLabel], and reloads grid-scoped preferences. When a Linden or local world
     * session is active or reconnecting, preserves the session's active cache namespace.
     */
    fun syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Grid {
        val sessionActive = isPrimarySessionActiveOrReconnecting()
        val effectiveGrid = resolveActiveGrid()
        _activeGrid.value = effectiveGrid
        if (sessionActive) {
            return effectiveGrid
        }
        val targetKey = GridCacheKey.fromGrid(effectiveGrid)
        prefs.activeGridCacheKey = targetKey
        activeGridDisplayLabel.value = effectiveGrid.label
        val effectiveClearUntilRelog = clearUntilRelogGroupSnoozes || targetKey != caches.activeGridKey()
        reloadGridScopedPrefs(
            targetKey = targetKey,
            gridKey = effectiveGrid.key,
            clearUntilRelogGroupSnoozes = effectiveClearUntilRelog,
        )
        return effectiveGrid
    }

    private suspend fun switchActiveGridCacheToResolvedLocked(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ) {
        gridCacheMutex.withLock {
            val _ = switchActiveGridCacheForResolvedGridLocked(
                clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
            )
        }
    }

    /**
     * Switches active grid caches to [resolveActiveGrid] while the caller already holds
     * [gridCacheMutex]. Returns `true` if the active disk cache namespace changed.
     */
    suspend fun switchActiveGridCacheForResolvedGridLocked(
        clearUntilRelogGroupSnoozes: Boolean = false,
    ): Boolean {
        if (isPrimarySessionActiveOrReconnecting()) return false
        val effectiveGrid = resolveActiveGrid()
        _activeGrid.value = effectiveGrid
        val previousCacheKey = caches.activeGridKey()
        switchActiveGridCacheLocked(
            grid = effectiveGrid,
            updateLindenSession = effectiveGrid.kind != DestinationKind.LINKPOINT_WORLD,
            clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
        )
        return caches.activeGridKey() != previousCacheKey
    }

    fun reloadAccountScopedPreferencesFromStore() {
        val accountKey = activeAccountKey()
        val legacyAccount = legacyActiveAccountKey()
        refreshOutfitLookbookState()
        reloadContactSets()
        reloadVipFriendIds()
        reloadRecentPeople()
        aoProfile.value = prefs.loadAoProfile(accountKey, legacyAccount)
        assetBlacklistStore.loadPermanent(
            entries = prefs.loadAssetBlacklist(accountKey, legacyAccount),
            clearTemporary = false,
            selfAvatarId = session.selfId,
        )
        mediaDomainFilterStore.loadPermanent(
            rules = prefs.loadMediaFilterRules(accountKey, legacyAccount),
            clearSession = false,
        )
        lindenLedger.reloadGuardrails(accountKey)
    }

    private fun activeGridLabel(): String = activeGrid.value.label

    @Volatile
    var foregroundServiceTimedOut: Boolean = false
        private set

    @Volatile
    var timedOutForegroundServiceTypes: Int = 0
        private set

    fun onForegroundServiceTimeout(
        timedOutFgsTypes: Int,
        serviceStopped: Boolean,
    ) {
        bugReporter.recordBreadcrumb(
            "service",
            "Foreground service timeout: types=$timedOutFgsTypes stopped=$serviceStopped",
        )
        timedOutForegroundServiceTypes = timedOutForegroundServiceTypes or timedOutFgsTypes
        val actions = resolveForegroundServiceTimeoutActions(
            timedOutFgsTypes = timedOutFgsTypes,
            serviceStopped = serviceStopped,
        )
        if (actions.markServiceTimedOut) {
            foregroundServiceTimedOut = true
        }
        if (actions.stopVoice) {
            hangUpVoiceCall()
        }
        if (actions.stopMedia) {
            parcelAudio.stopFromMediaControls()
            val nm = app.getSystemService(NotificationManager::class.java)
            val _ = runCatching { nm?.cancel(ViewerService.MEDIA_NOTIFICATION_ID) }
        }
    }

    fun clearForegroundServiceTimeoutState() {
        foregroundServiceTimedOut = false
        timedOutForegroundServiceTypes = 0
        ViewerService.clearTimedOutTypes()
    }

    fun syncForegroundService(
        statusOverride: String? = null,
        foregroundEligible: Boolean = appInForeground.value,
        autoReconnectActive: Boolean = isAutoReconnectActive(),
    ) {
        val st = resolveForegroundServiceConnectionState(
            connectionState = session.state.value,
            loginInProgress = loginUi.value is LoginUi.Working,
            autoReconnectState = autoReconnectState.value,
            autoReconnectActive = autoReconnectActive,
            companionState = companionSessionManager.effectiveConnectionState(),
        )
        val vs = session.voice.state.value
        val pa = parcelAudio.state.value
        val voiceActive = vs == VoiceSessionState.CONNECTED ||
            vs == VoiceSessionState.CONNECTING ||
            session.voice.voiceContinuityActive.value
        val mediaActive = resolveForegroundServiceMediaActive(
            mediaActive = pa.isAnyStreamActive,
            mediaContinuityActive = pa.mediaContinuityActive,
        )
        val gridLabel = activeGridLabel()
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName
        val effectiveAutoReconnect = resolveEffectiveAutoReconnectState(
            primaryState = autoReconnectState.value,
            companionState = companionSessionManager.companionAutoReconnectState.value,
        )
        val resolvedStatus = statusOverride?.takeIf { it.isNotBlank() }
            ?: if (st == ConnectionState.RECONNECTING) ViewerHostBridge.formatAutoReconnectStatus(app, effectiveAutoReconnect) else null
        val resolvedNowPlaying = pa.nowPlayingBanner?.takeIf { it.isNotBlank() }
        val resolvedVoiceCallLabel = session.voice.activeCallLabel.value?.takeIf { it.isNotBlank() }
        val companionCount = companionSessionManager.activeSessionCount()
        val liveSetNotificationState = performanceDeckController.currentNotificationState()
        val privacyPolicy = currentNotificationPrivacyPolicy()
        val serviceRunning = ViewerService.isRunning && !ViewerService.stopPending
        if (serviceRunning) {
            scope.launch(Dispatchers.Main) {
                ViewerService.updateNotification(
                    context = app,
                    statusText = resolvedStatus,
                    clearStatusText = resolvedStatus == null,
                    voiceActive = voiceActive,
                    mediaActive = mediaActive,
                    nowPlaying = resolvedNowPlaying,
                    clearNowPlaying = resolvedNowPlaying == null,
                    connectionState = st,
                    gridName = gridLabel,
                    regionName = regionName,
                    masterMuted = audioSettings.value.masterMuted,
                    voiceConnecting = vs == VoiceSessionState.CONNECTING,
                    voiceMuted = session.voice.microphoneMuted.value,
                    voiceSpeakerOn = voiceEngine.audioRoutingState.value.isSpeakerActive,
                    voiceCallLabel = resolvedVoiceCallLabel,
                    clearVoiceCallLabel = resolvedVoiceCallLabel == null,
                    companionCount = companionCount,
                    liveSetNotificationState = liveSetNotificationState,
                    clearLiveSetNotificationState = liveSetNotificationState == null,
                    privacyPolicy = privacyPolicy,
                )
            }
            return
        }
        if (!shouldStartForegroundServiceInSync(serviceRunning = false, foregroundEligible = foregroundEligible)) {
            bugReporter.recordBreadcrumb(
                "service",
                "Foreground service start skipped while backgrounded (timedOut=$foregroundServiceTimedOut)",
            )
            return
        }
        val intent = Intent(app, ViewerService::class.java)
            .putExtra(ViewerService.EXTRA_ACTIVE_SESSION, true)
            .putExtra(ViewerService.EXTRA_STATE, st.name)
            .putExtra(ViewerService.EXTRA_GRID_NAME, gridLabel)
            .putExtra(ViewerService.EXTRA_REGION_NAME, regionName)
            .putExtra(ViewerService.EXTRA_VOICE_ACTIVE, voiceActive)
            .putExtra(ViewerService.EXTRA_VOICE_CONNECTING, vs == VoiceSessionState.CONNECTING)
            .putExtra(ViewerService.EXTRA_VOICE_MUTED, session.voice.microphoneMuted.value)
            .putExtra(ViewerService.EXTRA_VOICE_SPEAKER_ON, voiceEngine.audioRoutingState.value.isSpeakerActive)
            .putExtra(ViewerService.EXTRA_VOICE_CALL_LABEL, session.voice.activeCallLabel.value)
            .putExtra(ViewerService.EXTRA_MEDIA_ACTIVE, mediaActive)
            .putExtra(ViewerService.EXTRA_NOW_PLAYING, pa.nowPlayingBanner)
            .putExtra(ViewerService.EXTRA_FOREGROUND_ELIGIBLE, foregroundEligible)
            .putExtra(ViewerService.EXTRA_MASTER_MUTED, audioSettings.value.masterMuted)
            .putExtra(ViewerService.EXTRA_COMPANION_COUNT, companionCount)
            .putExtra(ViewerService.EXTRA_HIDE_NAMES, privacyPolicy.hideNames)
            .putExtra(ViewerService.EXTRA_HIDE_LOCATION, privacyPolicy.hideLocation)
            .apply {
                putLiveSetNotificationExtras(liveSetNotificationState)
                if (resolvedStatus != null) {
                    putExtra(ViewerService.EXTRA_STATUS, resolvedStatus)
                }
            }
        scope.launch(Dispatchers.Main.immediate) {
            runCatching { app.startForegroundService(intent) }
                .onFailure { t ->
                    bugReporter.recordBreadcrumb("service", "Foreground service sync skipped: ${t.message ?: t::class.simpleName}")
                }
        }
    }

    fun currentNotificationPrivacyPolicy(): NotificationPrivacyPolicy = PrivacyShieldPolicy.resolveNotificationPrivacy(
        privacyShieldActive = privacyShieldState.value.isActive,
        canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
        canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
    )

    fun currentWearCompanionPrivacyPolicy(): WearCompanionPrivacyPolicy = WearCompanionPrivacyPolicy.resolve(
        privacyShieldActive = privacyShieldState.value.isActive,
        canShowNames = !rlvaEnabled.value || session.rlva.canShowNames(),
        canShowLocation = !rlvaEnabled.value || session.rlva.canShowLocation(),
    )

    private fun stopSessionForegroundService() {
        if (companionSessionManager.hasActiveCompanionSessions() || companionSessionManager.hasActiveAutoReconnect()) {
            syncForegroundService()
            return
        }
        stopViewerService()
    }

    // Retained for auto-relogin only (Lumiya keeps authParams in memory for the
    // process lifetime). Cleared on explicit logout / alt switch; never persisted
    // beyond the existing opt-in saved-password store.
    private val _userWantsConnected = MutableStateFlow(false)
    private var userWantsConnected: Boolean
        get() = _userWantsConnected.value
        set(value) {
            _userWantsConnected.value = value
        }

    @Volatile private var retainedGrid: Grid? = null

    private val _activeGrid = MutableStateFlow(Grid.byKey(prefs.gridKey, customGrids.value))

    /** Read-only active grid for the current session (or selected login grid when disconnected). */
    val activeGrid: StateFlow<Grid> = _activeGrid.asStateFlow()

    @Volatile private var retainedName: String = ""

    @Volatile private var retainedSecret: String = ""

    @Volatile private var retainedRemember: Boolean = false

    @Volatile private var wasConnected = false
    private val _observedConnected = MutableStateFlow(false)
    val observedConnectedForTesting: StateFlow<Boolean> = _observedConnected.asStateFlow()

    private val _sessionStateCollectorProcessedCount = MutableStateFlow(0L)

    /**
     * Number of session-state emissions the background collector has fully
     * processed. Lets tests deterministically await the initial DISCONNECTED
     * emission instead of sleeping on the wall clock.
     */
    val sessionStateCollectorProcessedCountForTesting: StateFlow<Long> =
        _sessionStateCollectorProcessedCount.asStateFlow()

    @Volatile private var lastDisconnectWasKick = false

    /**
     * Non-null when a previous process died mid-Filament-OpenGL-ES-attempt (or
     * with a legacy 2-part non-Vulkan marker): the persisted backend is reverted
     * to Lumiya GLES and a persistent crash-recovery notice is recorded in
     * [Prefs.renderCrashRecoveryNotice]. When the interrupted attempt used
     * Vulkan, [recoverInterruptedRenderAttempt] instead latches Auto mode to
     * Filament OpenGL ES first and returns `null`.
     */
    private val interruptedRenderAttemptApi: FilamentGraphicsApi? =
        recoverInterruptedRenderAttempt(
            prefs = prefs,
            currentAppVersion = RenderBackendProbe.currentAppVersionToken(app),
        )

    /** Active 3D rendering backend (Filament PBR or Lumiya-inspired OpenGL ES 3.0/2.0). */
    val renderEngineBackend = MutableStateFlow(
        RenderEngineBackend.byKey(prefs.renderEngineBackendKey).also { backend ->
            if (backend == RenderEngineBackend.FILAMENT && prefs.renderCrashRecoveryNotice.isNotEmpty()) {
                prefs.renderCrashRecoveryNotice = ""
            }
        },
    )

    /** Selected Filament graphics API preference (Auto, Vulkan, or OpenGL ES). */
    val filamentGraphicsApi = MutableStateFlow(
        FilamentGraphicsApi.byKey(prefs.filamentGraphicsApiKey),
    )

    /** Monotonic nonce incremented when the user explicitly retries Filament/Vulkan after a latch or revert. */
    val renderEngineRetryNonce = MutableStateFlow(0)

    /** Live 3D render engine capability probe & Filament -> OpenGL ES auto-fallback state. */
    val renderBackendStatus = MutableStateFlow(
        RenderBackendProbe.detectDeviceGlEsVersion(app).let { (major, minor) ->
            val capability = RenderBackendProbe.detectDeviceVulkanCapability(app, allowEglProbe = false)
            val recoveredApi = interruptedRenderAttemptApi ?: if (renderEngineBackend.value == RenderEngineBackend.OPENGL_ES) {
                RenderBackendProbe.decodeCrashRecoveryNotice(prefs.renderCrashRecoveryNotice)
            } else {
                null
            }
            if (recoveredApi != null) {
                RenderBackendProbe.buildCrashRecoveryFallback(
                    apiPreference = recoveredApi,
                    glesMajor = major,
                    glesMinor = minor,
                    vulkanCapability = capability,
                )
            } else {
                RenderBackendProbe.evaluatePreFlight(
                    requested = renderEngineBackend.value,
                    glesMajor = major,
                    glesMinor = minor,
                    filamentApiPreference = filamentGraphicsApi.value,
                    vulkanCapability = capability,
                    vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
                )
            }
        },
    )

    /** One-shot request for MoreScreen to open Settings directly (e.g. from the fallback notice). */
    val openSettingsRequested = MutableStateFlow(false)

    /** Optional one-shot LazyColumn item key for [SettingsScreen] to scroll to on open. */
    val openSettingsTargetKey = MutableStateFlow<String?>(null)
    val openSoundTargetKey = MutableStateFlow<String?>(null)

    /** Developer Mode switch gating the floating 3D Render Diagnostics Inspector on WorldScreen. */
    val developerModeEnabled = MutableStateFlow(prefs.developerModeEnabled)

    /** Developer toggle forcing keypad / flip-phone navigation and soft-key bar on touch devices. */
    val keypadModeOverrideEnabled = MutableStateFlow(prefs.keypadModeOverrideEnabled)

    /** App-wide LIFO soft-key host coordinating screen and modal soft-key hints & hardware dispatch. */
    val softKeyHost = SoftKeyHost(
        isInterceptBlocked = { worldInput.captureListener != null },
        isExternalTextInputFocused = { worldInput.textInputFocused },
    )

    /** Performance Monitor overlay toggle on WorldScreen. */
    val performanceMonitorEnabled = MutableStateFlow(prefs.performanceMonitorEnabled)

    /** Compact render stats HUD strip toggle on WorldScreen (Filament/GLES FPS, avatars, meshes). */
    val showRenderStats = MutableStateFlow(prefs.showRenderStats)

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggle on WorldScreen. */
    val showLagMeter = MutableStateFlow(prefs.showLagMeter)

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    val telemetryVerbosity = MutableStateFlow(prefs.telemetryVerbosity)

    /** Controls self avatar & attachment visibility while camera is in Mouselook. */
    val mouselookSelfVisibility = MutableStateFlow(prefs.mouselookSelfVisibility)

    /** Backward-compatible boolean flow; prefer [mouselookSelfVisibility]. */
    val hideSelfInMouselook = MutableStateFlow(prefs.hideSelfInMouselook)

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    val showHudsInMouselook = MutableStateFlow(prefs.showHudsInMouselook)

    /** Effective predictive preloading policy gated on tier, battery saver, thermal, and cellular data saver. */
    val effectivePredictivePreloading: StateFlow<Boolean> = ReactivePreloadingPolicy.effectivePredictivePreloadingFlow(this)

    /** Reactive per-pass avatar prefetch cap derived from live [deviceTierState]. */
    val avatarPrefetchMaxAvatars: StateFlow<Int> = ReactivePreloadingPolicy.avatarPrefetchMaxAvatarsFlow(scope, deviceTierState)

    /** Shared predictive frustum texture preloader synced by [effectivePredictivePreloading] and observed in Settings. */
    val predictivePreloader = PredictiveTexturePreloader().apply { enabled = effectivePredictivePreloading.value }

    /** Session-scoped texture, geometry, and pre-packed vertex/index pool preserved across backend swaps. */
    val sharedRenderPool = SharedRenderResourcePool().also { pool ->
        pool.configureDeviceMemory(
            totalMemBytes = _deviceHardwareProfile.value.totalRamBytes,
            isLowRamDevice = _deviceHardwareProfile.value.isLowRamDevice,
        )
        pool.applyBudgetProfile(memoryBudgetProfile)
        meshes.updateCacheLimits(
            maxRawCacheBytes = memoryBudgetProfile.meshRawCacheBytes,
            maxDecodedEntries = memoryBudgetProfile.meshDecodedCacheEntries,
            maxDecodedCacheBytes = memoryBudgetProfile.meshDecodedCacheBytes,
        )
        materials.updateCacheLimits(memoryBudgetProfile.materialCacheBytes)
        sculpts.updateCacheLimits(memoryBudgetProfile.sculptCacheBytes)
        localTextureController.syncStudioLocalAssetStoreBudget(deviceTier)
    }

    /** Registry of active 3D render engines; initialized before `init` so async GPU reclassification can dispatch cache invalidation safely. */
    val activeRenderEngineRegistry = ActiveRenderEngineRegistry()

    /** Live predictive mipmap preloading telemetry for Settings and diagnostics. */
    val predictivePreloadTelemetry: StateFlow<PredictivePreloadTelemetry> get() = predictivePreloader.telemetry

    /** User-saved named Second Life–style graphics presets. */
    val savedGraphicsPresets = MutableStateFlow(prefs.loadSavedGraphicsPresets())

    /** OpenXR interpupillary distance in millimeters (55..74 mm). */
    val xrIpdMm = MutableStateFlow(prefs.xrIpdMm)

    /** Hardware IMU head tracking toggle for OpenXR / stereo mode. */
    val xrHeadTrackingEnabled = MutableStateFlow(prefs.xrHeadTrackingEnabled)

    val _handheldGyroEnabled = MutableStateFlow(prefs.handheldGyroEnabled)

    /** Hardware rotation-vector gyroscope look toggle for handheld mono mode (default off). */
    val handheldGyroEnabled: StateFlow<Boolean> = _handheldGyroEnabled.asStateFlow()

    val _disableCameraConstraints = MutableStateFlow(prefs.disableCameraConstraints)

    /** Expand camera zoom limit to 496m and bypass simulator constraint planes while preserving RLVa limits (default off). */
    val disableCameraConstraints: StateFlow<Boolean> = _disableCameraConstraints.asStateFlow()

    /** Active 3D in-world Area Search beacon, or null when cleared. */
    val activeBeacon = MutableStateFlow<WorldBeacon?>(null)

    /** Live non-destructive 3D diagnostic filter (category beacons, Highlight Transparent, and visibility overrides). */
    val renderDebugFilter = MutableStateFlow(
        RenderDebugFilter(
            mouselookSelfVisibility = prefs.mouselookSelfVisibility,
            showPropertyLines = prefs.showPropertyLines,
            showLandOwners = prefs.showLandOwners,
            banLineMode = prefs.banLineMode,
        ),
    )

    /** Saved Phototools camera bookmarks (persisted in [Prefs], bounded to 50). */
    val cameraBookmarks = MutableStateFlow<List<CameraBookmark>>(prefs.loadCameraBookmarks())
    val cameraRails = MutableStateFlow<List<app.linkpoint.core.scene.CameraRail>>(prefs.loadCameraRails())

    /** One-shot camera focus target requested by Area Search or WorldActionSheet. */
    val focusCameraTarget = MutableStateFlow<CameraFocusTarget?>(null)

    /** Quick-touch mode toggle: short 3D taps send ObjectGrab/ObjectDeGrab directly instead of opening the sheet. */
    val quickTouchEnabled = MutableStateFlow(prefs.quickTouchEnabled)

    /** Hardware key bound to foreground spatial voice Push-to-Talk (defaults to OFF). */
    val voiceHardwarePttBinding = MutableStateFlow(prefs.voiceHardwarePttBinding)

    /** Anchored 8-slice radial pie menu toggle for in-world object/avatar picks. */
    val radialPieMenuEnabled = MutableStateFlow(prefs.radialPieMenuEnabled)

    val hapticFeedbackEnabled get() = hapticsController.hapticFeedbackEnabled
    val worldHapticsEnabled get() = hapticsController.worldHapticsEnabled
    val gamepadRumbleEnabled get() = hapticsController.gamepadRumbleEnabled
    val worldHapticsIntensity get() = hapticsController.worldHapticsIntensity
    val worldHapticsQuietMode get() = hapticsController.worldHapticsQuietMode
    val musicBeatHapticsEnabled get() = hapticsController.musicBeatHapticsEnabled
    val musicBeatHapticsIntensity get() = hapticsController.musicBeatHapticsIntensity
    val worldHaptics: WorldHapticEngine get() = hapticsController.worldHaptics
    val parcelBeatHub get() = danceDeckController.parcelBeatHub
    val beatClock get() = danceDeckController.beatClock
    val danceDeckState get() = danceDeckController.danceDeckState
    val syncedGroupDanceState get() = danceDeckController.syncedGroupDanceState

    /** In-app reduced motion preference that suppresses non-essential animations alongside system settings. */
    val reduceMotionEnabled = MutableStateFlow(prefs.reduceMotionEnabled)

    /** Optional CRT scanline & subtle phosphor vignette overlay when Pip-Boy layout is active. */
    val crtEffectsEnabled = MutableStateFlow(prefs.crtEffectsEnabled)

    /** Optional Liquid Glass AGSL refractive shaders, frosted backdrop blur, and silk wave atmosphere. */
    val glassEffectsEnabled = MutableStateFlow(prefs.glassEffectsEnabled)

    /**
     * Live effective UI effects policy combining user preferences, live [deviceTierState],
     * live power/thermal telemetry from [displayPowerMonitor], and reduced-motion preference.
     */
    val uiEffectsState: StateFlow<UiEffectsState> = combine(
        combine(crtEffectsEnabled, glassEffectsEnabled, layout) { crtPref, glassPref, layoutKey ->
            Triple(crtPref, glassPref, layoutKey)
        },
        deviceTierState,
        displayPowerMonitor.telemetry,
        reduceMotionEnabled,
    ) { (crtPref, glassPref, layoutKey), tier, telemetry, reduceMotion ->
        val effectiveHardwareTier = if (tier == DeviceTier.CONSTRAINED) {
            DeviceHardwareTier.CONSTRAINED
        } else {
            prefs.hardwareTier
        }
        UiEffectsPolicy.resolve(
            crtPreference = crtPref,
            glassPreference = glassPref,
            hardwareTier = effectiveHardwareTier,
            powerState = telemetry.powerState,
            reducedMotion = reduceMotion,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(layoutKey),
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = UiEffectsPolicy.resolve(
            crtPreference = prefs.crtEffectsEnabled,
            glassPreference = prefs.glassEffectsEnabled,
            hardwareTier = if (_deviceTier.value == DeviceTier.CONSTRAINED) {
                DeviceHardwareTier.CONSTRAINED
            } else {
                prefs.hardwareTier
            },
            powerState = displayPowerMonitor.telemetry.value.powerState,
            reducedMotion = prefs.reduceMotionEnabled,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(prefs.layoutKey),
        ),
    )

    /** Semantic Large Type typography scale across all layout packs. */
    val largeTypeEnabled = MutableStateFlow(prefs.largeTypeEnabled)

    /** Independent Compact Density Mode override applying tighter spacing while keeping 48dp touch targets. */
    val compactDensityEnabled = MutableStateFlow(prefs.compactDensityEnabled)
    val desktopFloatersEnabled = MutableStateFlow(prefs.desktopFloatersEnabled)

    /** Debug builds only: a tab to switch to (set by an intent extra). */
    val debugTab = MutableStateFlow<String?>(null)

    /** Set when the resident picks someone to message; the chat screen opens that conversation. */
    val imTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Active resident or in-world object L$ payment modal target, or null when closed. */
    val paymentTarget = MutableStateFlow<PaymentTarget?>(null)

    /** Active resident profile modal target (self or another resident), or null when closed. */
    val profileTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Active inventory share picker modal target (recipient resident), or null when closed. */
    val inventoryShareTarget = MutableStateFlow<InventoryShareTarget?>(null)

    /** Pending inventory drag payload dropped onto the Chat tab selector to be handled by ChatScreen. */
    val pendingChatDropPayload = MutableStateFlow<app.linkpoint.viewer.ui.InventoryDragPayload?>(null)

    /** Latest inventory share outcome reported to the originating social surface. */
    val inventoryShareFeedback = MutableStateFlow<InventoryShareFeedback?>(null)
    private var inventoryShareFeedbackSeq = 0L

    /** Active Report Abuse modal target (resident, object, or general region report), or null when closed. */
    val abuseReportTarget = MutableStateFlow<AbuseReportTarget?>(null)

    /** Set when the resident opens a group chat from Groups; the chat screen switches to Groups and starts the session. */
    val groupTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** Set when the resident starts or opens an ad-hoc conference; ChatScreen opens it in Messages. */
    val conferenceTarget = MutableStateFlow<Pair<UUID, String>?>(null)

    /** In-memory per-thread sent-message history buffers cleared on account switch or logout. */
    val chatSentHistory = ChatSentHistoryStore()

    /** In-memory session-scoped map of dismissed 1-to-1 IM peers to dismissal timestamps. */
    val dismissedImThreads = ImDismissedThreadStore()

    /** In-memory session-scoped chat thread selection, filters, transcript search, and scroll anchors. */
    val chatNavigationState = ChatNavigationStateStore()

    /** One-shot request to open ChatScreen on a specific sub-tab (`0` = Local, `1` = Messages, `2` = Groups). */
    val chatTabTarget = MutableStateFlow<Pair<Long, Int>?>(null)

    /** One-shot request to expand the notices panel for a group opened via a group notice notification. */
    val groupNoticeTarget = MutableStateFlow<UUID?>(null)
    private var chatNavSeq = 0L

    /** Optional target sub-tab inside PeopleHubScreen (e.g. legacy `debug_tab=RADAR` -> Nearby). */
    val peopleHubTab = MutableStateFlow<app.linkpoint.viewer.ui.PeopleHubTab?>(null)

    /** External SLurl destination waiting to prefill LoginScreen's start location when disconnected. */
    val pendingLoginDestination = MutableStateFlow<SlurlDestination?>(null)

    /** Inbound `linkpoint://pair/local-region?...` invite (e.g. via NFC tap) awaiting confirmation. */
    val pendingLocalRegionPairing = MutableStateFlow<app.linkpoint.core.tools.PairingPayload.LocalRegion?>(null)

    /** Inbound resident pass, group invite, or L$ payment request queued while disconnected. */
    val pendingDisconnectedPassPayload = MutableStateFlow<app.linkpoint.core.tools.PairingPayload?>(null)

    /** Inbound shared image/text or Upload Texture shortcut queued for AssetUploadScreen. */
    val pendingInboundUpload = MutableStateFlow<PendingInboundUpload?>(null)

    /** Inbound shared plain text awaiting in-app destination selection or Direct Share routing. */
    val pendingInboundTextShare = MutableStateFlow<PendingInboundTextShare?>(null)

    /** Disconnected launcher shortcut action (Teleport Home / Favorite Landmark) queued until login. */
    val pendingShortcutAction = MutableStateFlow<PendingShortcutAction?>(null)

    /** External SLurl destination awaiting explicit resident confirmation before teleporting in-session. */
    val pendingTeleportPrompt = MutableStateFlow<SlurlDestination?>(null)

    /** Event reminder SLURL targeting a different grid than the active grid, awaiting explicit user confirmation. */
    data class CrossGridReminderTeleportPrompt(
        val slurl: String,
        val reminderGridScope: String,
        val activeGridScope: String,
        val reminderId: String? = null,
    )

    val pendingCrossGridReminderTeleport = MutableStateFlow<CrossGridReminderTeleportPrompt?>(null)

    /** SLurl destination queued from chat or social cards to prefill and view on the World Map tab. */
    val pendingMapDestination = MutableStateFlow<SlurlDestination?>(null)

    /** Pending `secondlife:///app/chat/<channel>/<text>` command awaiting explicit user confirmation. */
    val pendingChatCommandPrompt = MutableStateFlow<PendingChatCommand?>(null)

    /** Pending `linkpoint://routine/<id>` trigger awaiting explicit user confirmation. */
    val pendingRoutineTrigger = MutableStateFlow<PendingRoutineTrigger?>(null)

    /** In-app group profile inspector opened via a `secondlife:///app/group/<uuid>/about` URI. */
    val groupInspectorState = MutableStateFlow<UriGroupInspectorState?>(null)

    /** In-app parcel info inspector opened via a `secondlife:///app/parcel/<uuid>/about` URI. */
    val parcelInspectorState = MutableStateFlow<UriParcelInspectorState?>(null)

    /** Pending sensitive agent action URI (`pay`, `offerteleport`, `requestfriend`, `removefriend`, `mute`, `unmute`). */
    val pendingAgentActionPrompt = MutableStateFlow<PendingUriAgentAction?>(null)

    /** Object info bottom sheet opened via a `secondlife:///app/objectim/<uuid>?...` URI. */
    val pendingObjectImInfo = MutableStateFlow<PendingObjectImInfo?>(null)

    /** In-app experience profile inspector opened via a `secondlife:///app/experience/<uuid>/profile` URI. */
    val experienceInspectorState = MutableStateFlow<UriExperienceInspectorState?>(null)

    /** In-app classified inspector opened via a `secondlife:///app/classified/<uuid>/about` URI. */
    val classifiedInspectorState = MutableStateFlow<UriClassifiedInspectorState?>(null)

    /** In-app event inspector opened via a `secondlife:///app/event/<id>/about` URI. */
    val eventInspectorState = MutableStateFlow<UriEventInspectorState?>(null)

    /** Transient command token for an unsupported `secondlife:///app/<command>` URI notice. */
    val pendingUnsupportedUriNotice = MutableStateFlow<String?>(null)

    private var groupInspectorJob: kotlinx.coroutines.Job? = null
    private var parcelInspectorJob: kotlinx.coroutines.Job? = null
    private var experienceInspectorJob: kotlinx.coroutines.Job? = null
    private var classifiedInspectorJob: kotlinx.coroutines.Job? = null
    private var eventInspectorJob: kotlinx.coroutines.Job? = null

    /** Persisted + live recent teleport locations for the searchable dropdown picker (newest first). */
    val recentTeleportLocations = MutableStateFlow(prefs.loadRecentTeleportLocations(prefs.gridKey))

    /** Aurora-Viewer shader, god-rays, sky-aurora, fog, bloom, and progressive streaming config. */
    val auroraSettings = MutableStateFlow(
        AuroraRenderSettings(
            godRaysEnabled = prefs.auroraGodRaysEnabled,
            godRaysIntensity = prefs.auroraGodRaysIntensity,
            skyAuroraEnabled = prefs.auroraSkyEnabled,
            skyAuroraIntensity = prefs.auroraSkyIntensity,
            skyAuroraForcePreview = false,
            fogDensityMultiplier = prefs.auroraFogDensityMultiplier,
            bloomStrength = prefs.auroraBloomStrength,
            progressiveAvatarStreaming = prefs.auroraProgressiveAvatarStreaming,
            avatarLoadingSilhouetteMode = prefs.auroraAvatarLoadingSilhouetteMode,
        ).normalized(),
    )

    /** Live avatar quick hover-height offset in meters (`-2.00..+2.00`). */
    val localHoverHeight = MutableStateFlow(0f)
    private val hoverSyncDebouncer = HoverSyncDebouncer.forSession(scope, session)

    /** Aurora dynamic weather settings (persisted preset + live intensity/wind/lightning). */
    val weatherSettings = MutableStateFlow(WeatherPreset.fromKey(prefs.weatherPresetKey).toSettings())

    /** Hoisted Phototools & Quick-Prefs sky preset and sun orientation state. */
    val phototoolsSkyState = MutableStateFlow(PhototoolsSkyState())

    /** Filament cinematic color grading, look filters, Depth of Field, and Studio Backdrops. */
    val cinematicLook = MutableStateFlow(prefs.loadCinematicLook())

    /** Ephemeral live A/B comparison state (press-and-hold bypass, split-wipe, pinned reference A). Never persisted. */
    val cinematicLookComparison = MutableStateFlow(CinematicLookComparisonState.DEFAULT)
    val savedLookPresets = MutableStateFlow(prefs.loadSavedLookPresets())

    /** Black Dragon–inspired local Avatar Poser state and saved user presets. */
    val avatarPoseState = MutableStateFlow(AvatarPoseState.INACTIVE)
    val multiAvatarPoseState = MutableStateFlow(MultiAvatarPoseState.EMPTY)
    val avatarPoseTimelineState = MutableStateFlow(AvatarPoseTimelineState.EMPTY)
    val customPosePresets = MutableStateFlow(AvatarPoser.parsePresets(prefs.savedPosePresetsJson))
    val customGroupPosePresets = MutableStateFlow(AvatarPoser.parseGroupPresets(prefs.savedGroupPosePresetsJson))

    /** Floating 3D Mini-Map HUD & active waypoint state. */
    val miniMapState = MutableStateFlow(
        MiniMapState(
            visible = prefs.miniMapVisible,
            autoCenter = prefs.miniMapAutoCenter,
            showChatRings = prefs.miniMapShowChatRings,
            showWhisperRing = prefs.miniMapShowWhisperRing,
            showChatRing = prefs.miniMapShowChatRing,
            showShoutRing = prefs.miniMapShowShoutRing,
            showObjects = prefs.miniMapShowObjects,
            showPropertyLines = prefs.miniMapShowPropertyLines,
            showParcelsForSale = prefs.miniMapShowParcelsForSale,
        ),
    )

    private var miniMapTrackingBeaconOwned: Boolean = false

    /** One-shot camera preset request triggered by MCP agents (`requestId to presetKey`). */
    val pendingCameraPreset = MutableStateFlow<Pair<Long, String>?>(null)

    /** One-shot avatar skeleton reset request observed by WorldScreen to invoke `renderer.resetAvatarSkeleton`. */
    val pendingSkeletonReset = MutableStateFlow<Long?>(null)

    val mcpBridge = McpSessionBridgeImpl(this)
    val quickRoutineRunner = QuickRoutineRunner(policy = mcpPolicy, bridge = mcpBridge)
    val quickRoutineStatus: StateFlow<QuickRoutineStatus> = quickRoutineRunner.status
    val canUndoQuickRoutineStateFlow = MutableStateFlow(false)
    val canUndoQuickRoutine: StateFlow<Boolean> = canUndoQuickRoutineStateFlow.asStateFlow()
    internal val recentCommandPaletteIdsStateFlow = MutableStateFlow<List<String>>(emptyList())
    val recentCommandPaletteIds: StateFlow<List<String>> = recentCommandPaletteIdsStateFlow.asStateFlow()
    val customRoutinesState = MutableStateFlow(prefs.loadCustomRoutines(prefs.activeGridCacheKey))
    val customRoutines: StateFlow<List<QuickRoutine>> = customRoutinesState.asStateFlow()
    val allRoutinesState = MutableStateFlow(
        BuiltInRoutines.ALL + customRoutinesState.value,
    )
    val allRoutines: StateFlow<List<QuickRoutine>> = allRoutinesState.asStateFlow()
    val automationRulesState = MutableStateFlow(
        (prefs.loadAutomationRules(prefs.activeGridCacheKey) ?: DefaultAutomationRules.STARTER_RULES).map { rule ->
            if (rule.gridScope.isBlank()) rule.copy(gridScope = prefs.activeGridCacheKey) else rule
        },
    )
    val automationRules: StateFlow<List<AutomationRule>> = automationRulesState.asStateFlow()
    val automationBannerStateFlow = MutableStateFlow<AutomationBannerState?>(null)
    val automationBannerState: StateFlow<AutomationBannerState?> = automationBannerStateFlow.asStateFlow()
    val automationRuleEngine = AutomationRuleEngine(
        runner = quickRoutineRunner,
        policy = mcpPolicy,
        scope = scope,
        rulesProvider = { automationRulesState.value },
        routinesProvider = { allRoutinesState.value },
        onBeforeExecute = { rule, routine, reason ->
            mcpController.onBeforeAutomaticRuleExecute(rule, routine, reason)
        },
    )
    val mcpStatus: StateFlow<McpRuntimeStatus> = McpRuntime.status
    val mcpRelayState: StateFlow<McpRelayConnectionState> = McpRuntime.relayState
    val mcpPermissions = mcpPolicy.permissions

    // Declared before mcpApprovalNotifications and init {} because mcpApprovalNotifications.start()
    // runs inside init {} and synchronously reads toneRotationDispatcher via channelRegistrationContextProvider.
    var toneRotationDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO
    private val toneRotationLock = Any()
    private val toneRotationJobs = HashMap<String, kotlinx.coroutines.Job>()
    private val toneRequestSeq = HashMap<String, Long>()

    val mcpPendingApprovals = mcpPolicy.pendingApprovals
    val mcpApprovalNotifications = McpApprovalNotificationController(
        scope = scope,
        pendingApprovals = mcpPolicy.pendingApprovals,
        appInForeground = appInForeground,
        isInPictureInPictureMode = isInPictureInPictureMode,
        poster = AndroidMcpApprovalNotificationPoster(
            context = app,
            ensureChannels = { backgroundNotifications.ensureChannelsRegistered() },
            ensureChannelsWithContext = { backgroundNotifications.ensureChannelsRegistered(it) },
            channelConfigProvider = { channel ->
                BackgroundNotificationChannelConfig(
                    revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                    toneUri = notificationToneUris.value[channel],
                )
            },
        ),
        doNotDisturb = session.doNotDisturb,
        notifyMcpApprovals = notifyMcpApprovals,
        channelRegistrationContextProvider = { toneRotationDispatcher },
    )
    val mcpAuditLog = mcpPolicy.auditLog
    val mcpKillSwitchEngaged = mcpPolicy.killSwitchEngaged
    val mcpApprovalTimeoutMs: StateFlow<Long> = mcpPolicy.approvalTimeoutMs
    val mcpAppFunctionsEnabled = MutableStateFlow(prefs.mcpAppFunctionsEnabled)
    val externalRoutineIntentEnabled = MutableStateFlow(prefs.externalRoutineIntentEnabled)
    val appFunctionsSync = AppFunctionsSyncController(
        backend = PlatformAppFunctionStateBackend(app),
        initialMasterEnabled = prefs.mcpAppFunctionsEnabled,
    )
    val appFunctionsSyncState: StateFlow<AppFunctionsSyncSnapshot> =
        appFunctionsSync.state
    val mcpAccessScope = MutableStateFlow(prefs.mcpAccessScope)
    val mcpLanEnabled = MutableStateFlow(
        prefs.mcpAccessScope == McpAccessScope.LAN || prefs.mcpAccessScope == McpAccessScope.REMOTE_PUBLIC,
    )
    val mcpPublicEndpointUrl = MutableStateFlow(prefs.mcpPublicEndpointUrl)
    val mcpRelayUrl = MutableStateFlow(prefs.mcpRelayUrl)
    val mcpPort = MutableStateFlow(prefs.mcpPort)
    val mcpTokensMutex = Mutex()
    val mcpBearerToken = MutableStateFlow("")
    val mcpRelayToken = MutableStateFlow("")
    val externalRoutineTriggerToken = MutableStateFlow("")

    /** Live UI navigation & overlay telemetry + remote automation triggers for MCP App Control. */
    val activeAppTab = MutableStateFlow("CHAT")
    private val chatScreenVisibleCount = java.util.concurrent.atomic.AtomicInteger(0)
    val chatScreenVisible = MutableStateFlow(false)
    fun setChatScreenVisible(visible: Boolean) {
        val next = if (visible) {
            chatScreenVisibleCount.incrementAndGet()
        } else {
            chatScreenVisibleCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        }
        chatScreenVisible.value = next > 0
    }
    val subViews = ScreenSubViewRegistry()
    val buildTransformClipboard = MutableStateFlow(BuildTransformClipboard())
    val buildShapeClipboard = MutableStateFlow(BuildShapeClipboard())
    val buildGridSettings = MutableStateFlow(prefs.loadBuildGridSettings())

    fun updateBuildGridSettings(transform: (app.linkpoint.core.scene.BuildGridSettings) -> app.linkpoint.core.scene.BuildGridSettings) {
        val next = transform(buildGridSettings.value).sanitized()
        if (next == buildGridSettings.value) return
        prefs.saveBuildGridSettings(next)
        buildGridSettings.value = next
    }

    val defaultCreationPermissions = MutableStateFlow(prefs.loadDefaultCreationPermissions())

    fun updateDefaultCreationPermissions(
        transform: (app.linkpoint.core.model.DefaultCreationPermissions) -> app.linkpoint.core.model.DefaultCreationPermissions,
    ) {
        val next = transform(defaultCreationPermissions.value).sanitized()
        if (next == defaultCreationPermissions.value) return
        prefs.saveDefaultCreationPermissions(next)
        defaultCreationPermissions.value = next
    }

    private val lslFolders = LslLocalIncludeFolderController(app, prefs)
    val lslPreprocessorConfig = lslFolders.lslPreprocessorConfig

    fun captureLslFolderSelectionVersion(): Long = lslFolders.captureLslFolderSelectionVersion()

    fun updateLslPreprocessorConfig(
        transform: (app.linkpoint.core.lsl.LslPreprocessorConfig) -> app.linkpoint.core.lsl.LslPreprocessorConfig,
    ) = lslFolders.updateLslPreprocessorConfig(transform)

    internal fun reloadLslPreprocessorConfigFromPrefs() = lslFolders.reloadLslPreprocessorConfigFromPrefs()

    fun setLslLocalIncludeFolder(
        treeUri: android.net.Uri,
        expectedSelectionVersion: Long = captureLslFolderSelectionVersion(),
        expectedFolderUri: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Result<Unit> = lslFolders.setLslLocalIncludeFolder(treeUri, expectedSelectionVersion, expectedFolderUri)

    fun clearLslLocalIncludeFolder(): Result<Unit> = lslFolders.clearLslLocalIncludeFolder()

    fun hasPersistedLslIncludeFolderPermission(
        uriString: String? = lslPreprocessorConfig.value.localIncludeFolderUri,
    ): Boolean = lslFolders.hasPersistedLslIncludeFolderPermission(uriString)

    /** Session-scoped inventory clipboard (Copy/Paste/Paste as Link); never persisted. */
    val inventoryClipboard = MutableStateFlow<List<InventoryClipboardItem>>(emptyList())

    /** Session-scoped inventory folder paths and tab-aware Back/Forward navigation controller; never persisted. */
    val inventoryNavigation = InventoryNavigationController(subViews = subViews)

    /** Session-scoped inventory Back/Forward folder navigation history; backed by [inventoryNavigation]. */
    val inventoryNavigationHistory: MutableStateFlow<InventoryNavigationHistoryState>
        get() = inventoryNavigation.history

    /** Session-scoped bounded inventory Undo/Redo coordinator; never persisted. */
    val inventoryUndoCoordinator = InventoryUndoCoordinator()

    /** Session-scoped per-instance inventory pane state and dual-pane coordinator; never persisted. */
    val inventoryPaneCoordinator = InventoryMultiPaneCoordinator()
    private val navigationRequestSeq = java.util.concurrent.atomic.AtomicLong(0L)
    val activePeopleHubTab = MutableStateFlow<String?>(null)
    val pendingTabNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val pendingTabReturnPreserve = MutableStateFlow<Long?>(null)
    val pendingInventoryReveal = MutableStateFlow<PendingInventoryRevealRequest?>(null)
    val pendingWearableEdit = MutableStateFlow<PendingWearableEditRequest?>(null)
    val pendingBuildStudioEdit = MutableStateFlow<PendingBuildStudioEditRequest?>(null)
    val pendingDesktopBuildCommand = MutableStateFlow<PendingDesktopBuildCommand?>(null)
    val buildUndoRedoAvailability = MutableStateFlow(BuildUndoRedoAvailability())
    val activeMoreSubscreen = MutableStateFlow<String?>(null)
    val pendingMoreNavigation = MutableStateFlow<Pair<Long, String?>?>(null)
    val pendingGroupLandNavigation = MutableStateFlow<Pair<Long, UUID>?>(null)
    val pendingMorePush = MutableStateFlow<Long?>(null)
    val activeWorldToolName = MutableStateFlow("NONE")
    val pendingWorldToolNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val pendingHud2dEditLayoutRequest = MutableStateFlow<Long?>(null)
    val zenModeActive = MutableStateFlow(layoutPackController.layoutState.value.zen)
    val pendingZenModeRequest = MutableStateFlow<Pair<Long, Boolean>?>(null)
    val activeStartupOverlay = MutableStateFlow("NONE")
    val pendingStartupOverlayNavigation = MutableStateFlow<Pair<Long, String>?>(null)
    val latestWorldStats = MutableStateFlow(WorldStats())

    private val resourcesReleased = java.util.concurrent.atomic.AtomicBoolean(false)
    private val spokenReadoutOutputListenerLock = Any()
    private var spokenReadoutNoisyReceiver: BroadcastReceiver? = null
    private var spokenReadoutAudioDeviceCallback: AudioDeviceCallback? = null
    private val exactAlarmPermissionReceiverLock = Any()
    private var exactAlarmPermissionReceiver: BroadcastReceiver? = null

    private fun onUiAudioSurfaceChanged(active: Boolean) {
        if (active) {
            syncSystemAudioPolicyObservation(uiAudioSurfaceActive = true)
        } else {
            syncSystemAudioPolicyObservation(uiAudioSurfaceActive = false)
            uiSounds.onAppBackgrounded()
            ViewerHostBridge.flushOfflineBuildStudioAutosave(this)
        }
    }

    private fun syncSystemAudioPolicyObservation(
        uiAudioSurfaceActive: Boolean = this.uiAudioSurfaceActive.value,
        spokenReadoutEnabled: Boolean = audioSettings.value.spokenReadoutEnabled,
        dndPresenceSyncEnabled: Boolean = syncAndroidDndToBusy.value,
        commuteBriefingActive: Boolean = commuteBriefingController.state.value.isActive,
    ) {
        if (resourcesReleased.get()) return
        if (uiAudioSurfaceActive || spokenReadoutEnabled || dndPresenceSyncEnabled || commuteBriefingActive) {
            systemAudioPolicyGate.startObserving()
            systemAudioPolicyGate.warmUpAsync()
        } else {
            systemAudioPolicyGate.stopObserving()
        }
    }

    private fun registerSpokenReadoutOutputListeners() {
        synchronized(spokenReadoutOutputListenerLock) {
            if (resourcesReleased.get()) return
            if (spokenReadoutNoisyReceiver == null) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                            spokenReadout.onAudioBecomingNoisy()
                        }
                    }
                }
                val registered = runCatching {
                    val _ = ContextCompat.registerReceiver(
                        app,
                        receiver,
                        IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        ContextCompat.RECEIVER_NOT_EXPORTED,
                    )
                }.isSuccess
                if (registered) {
                    spokenReadoutNoisyReceiver = receiver
                }
            }
            if (spokenReadoutAudioDeviceCallback == null) {
                val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
                if (am != null) {
                    val callback = object : AudioDeviceCallback() {
                        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                            if (!AndroidHeadsetRouteDetector.isHeadsetOutputConnected(app, voiceEngine.audioRoutingState)) {
                                spokenReadout.onAudioBecomingNoisy()
                            }
                        }
                    }
                    val registered = runCatching {
                        am.registerAudioDeviceCallback(callback, null)
                    }.isSuccess
                    if (registered) {
                        spokenReadoutAudioDeviceCallback = callback
                    }
                }
            }
        }
    }

    private fun unregisterSpokenReadoutOutputListeners() {
        val receiver: BroadcastReceiver?
        val callback: AudioDeviceCallback?
        synchronized(spokenReadoutOutputListenerLock) {
            receiver = spokenReadoutNoisyReceiver
            spokenReadoutNoisyReceiver = null
            callback = spokenReadoutAudioDeviceCallback
            spokenReadoutAudioDeviceCallback = null
        }
        if (receiver != null) {
            val _ = runCatching { app.unregisterReceiver(receiver) }
        }
        if (callback != null) {
            val am = runCatching { app.getSystemService(AudioManager::class.java) }.getOrNull()
            if (am != null) {
                val _ = runCatching { am.unregisterAudioDeviceCallback(callback) }
            }
        }
    }

    private fun registerExactAlarmPermissionReceiver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        synchronized(exactAlarmPermissionReceiverLock) {
            if (resourcesReleased.get() || exactAlarmPermissionReceiver != null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) {
                        backgroundKeepaliveScheduler.sync()
                    }
                }
            }
            val registered = runCatching {
                val _ = ContextCompat.registerReceiver(
                    app,
                    receiver,
                    IntentFilter(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.isSuccess
            if (registered) {
                exactAlarmPermissionReceiver = receiver
            }
        }
    }

    private fun unregisterExactAlarmPermissionReceiver() {
        val receiver = synchronized(exactAlarmPermissionReceiverLock) {
            exactAlarmPermissionReceiver.also { exactAlarmPermissionReceiver = null }
        }
        if (receiver != null) {
            val _ = runCatching { app.unregisterReceiver(receiver) }
        }
    }

    private fun releaseResources() {
        if (!resourcesReleased.compareAndSet(false, true)) return
        val _ = runCatching { layoutPackController.commitLayoutState() }
        val _ = runCatching { unregisterExactAlarmPermissionReceiver() }
        val _ = runCatching { backgroundKeepaliveScheduler.stop() }
        val _ = runCatching { unregisterSpokenReadoutOutputListeners() }
        val _ = runCatching { bluetoothAudioMonitor.stop() }
        val _ = runCatching { carModeMonitor.stop() }
        val _ = runCatching { commuteBriefingController.stop() }
        val _ = runCatching { dndPresenceSyncController.stop() }
        val _ = runCatching { systemAudioPolicyGate.stopObserving() }
        val _ = runCatching { soundController.release() }
        val _ = runCatching { uiSounds.release() }
        val _ = runCatching { spokenReadout.release() }
        val _ = runCatching { notificationTonePreview.release() }
        val _ = runCatching { inventorySoundPreview.release() }
        val _ = runCatching { incomingCallRingtone.release() }
        val _ = runCatching { voiceTelecomCoordinator.close() }
        val _ = runCatching { castCoordinator.release() }
        val _ = runCatching { audioFocusCoordinator.release() }
        val _ = runCatching { sharedRenderPool.shutdown() }
    }

    /**
     * Cancels [scope] and synchronously releases audio, voice, policy, and render-pool resources.
     * Safe to call multiple times and under Robolectric's paused main looper where
     * `Job.invokeOnCompletion` may not fire while child coroutines are suspended on `Dispatchers.Main`.
     */
    fun close() {
        val _ = runCatching { layoutPackController.commitLayoutState() }
        val _ = runCatching { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        releaseResources()
    }

    init {
        studioLocalAssetStore.setOnDiskEvictedListener { evictedIds ->
            localTextureController.handleStudioLocalTexturesDiskEvicted(evictedIds)
        }
        val _ = scope.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion {
            releaseResources()
        }
        val _ = scope.launch {
            var previousRegionHandle: Long? = null
            session.region
                .map { it?.handle }
                .distinctUntilChanged()
                .collect { handle ->
                    inventorySoundPreview.stop()
                    if (handle != null && previousRegionHandle != null && handle != previousRegionHandle) {
                        avatarPoserController.clearLiveAlignmentScope()
                        TerrainComposition.clearNoiseCache()
                        WorldPicker.trimMemory(aggressive = true)
                    }
                    if (handle != null) previousRegionHandle = handle
                }
        }
        val _ = scope.launch {
            session.state.collect { state ->
                if (state != ConnectionState.CONNECTED) {
                    val _ = liveBuildStudioSwatchRegistry.bind(null)
                }
                if (state == ConnectionState.CONNECTED) {
                    syncFavoriteLandmarkOrderFromPrefs()
                    syncUserProtectedFoldersFromPrefs()
                } else {
                    inventorySoundPreview.stop()
                    spokenReadout.clearQueue()
                }
            }
        }
        val _ = scope.launch {
            var initialized = false
            audioSettings.map { it.spokenReadoutEnabled }.distinctUntilChanged().collect { enabled ->
                if (enabled) {
                    registerSpokenReadoutOutputListeners()
                } else {
                    unregisterSpokenReadoutOutputListeners()
                }
                if (initialized) {
                    syncSystemAudioPolicyObservation(spokenReadoutEnabled = enabled)
                } else {
                    initialized = true
                }
            }
        }
        val _ = scope.launch {
            var initialized = false
            commuteBriefingController.state.map { it.isActive }.distinctUntilChanged().collect { active ->
                if (initialized || active) {
                    syncSystemAudioPolicyObservation(commuteBriefingActive = active)
                }
                initialized = true
            }
        }
        val _ = scope.launch {
            systemAudioPolicyGate.policyState.collect {
                notifySystemAudioPolicyChanged()
            }
        }
        val _ = scope.launch {
            kotlinx.coroutines.flow.combine(
                audioSettings.map { it.spokenReadoutEnabled }.distinctUntilChanged(),
                spokenReadout.state.map { it.isMuted }.distinctUntilChanged(),
            ) { enabled, muted ->
                enabled to muted
            }.collect { (enabled, muted) ->
                withContext(Dispatchers.Main) {
                    val _ = ViewerService.syncSpokenReadout(
                        context = app,
                        active = enabled,
                        muted = muted,
                    )
                }
            }
        }
        bluetoothAudioMonitor.start()
        carModeMonitor.start()
        systemAudioPolicyGate.startObserving()
        systemAudioPolicyGate.warmUpAsync()
        dndPresenceSyncController.start()
        val _ = scope.launch(Dispatchers.IO) {
            savedPasswordCount.value = prefs.savedPasswordCount()
        }
        if (prefs.mcpEnabled || prefs.externalRoutineIntentEnabled) {
            ensureMcpTokensLoadedAsync()
        }
        val _ = scope.launch(Dispatchers.IO) {
            val activeUpload = pendingInboundUpload.value
            val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
            val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
            val _ = InboundShareStager.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeStagedPath,
                keepDirPath = activeBatchDir,
            )
            val _ = BulkUploadSpooler.cleanupStaleDirs(
                cacheDir = app.cacheDir,
                keepDirPath = activeBulkUploadSpoolDirPath,
            )
            val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
            val _ = OfflineColladaExportHelper.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeColladaStagedExportPath,
            )
            val _ = AutoBugReporter.sweepExpiredSharedExports(File(app.cacheDir, "shared"))
            val _ = offlineOutboxStore.sweepOrphanedStagedBuilds()
        }
        McpRuntime.quickRoutineRunner = quickRoutineRunner
        McpRuntime.routinesProvider = { allRoutinesState.value }
        McpRuntime.appFunctionsEnabledProvider = { mcpAppFunctionsEnabled.value }
        McpRuntime.externalRoutineIntentEnabledProvider = { externalRoutineIntentEnabled.value }
        McpRuntime.externalRoutineTriggerTokenProvider = {
            externalRoutineTriggerToken.value.ifEmpty { prefs.externalRoutineTriggerToken }
        }
        McpRuntime.isSessionConnected = { session.state.value == ConnectionState.CONNECTED }
        McpRuntime.policyController = mcpPolicy
        McpRuntime.sessionBridge = mcpBridge
        mcpController.startAppFunctionsSync()
        session.setActiveGrid(initialGrid)
        session.setMaxBandwidthKbps(prefs.maxBandwidthKbps)
        syncFavoriteLandmarkOrderFromPrefs()
        syncUserProtectedFoldersFromPrefs()
        session.voice.engine = voiceEngine
        voiceEngine.setTelecomRouteSelector { deviceType ->
            voiceTelecomCoordinator.requestEndpointChange(deviceType)
        }
        voiceEngine.setTelecomResumeRequester {
            voiceTelecomCoordinator.requestResumeCall()
        }
        val _ = voiceTelecomCoordinator.registerAppOnStartup()
        session.voice.setPttEnabled(prefs.voicePttEnabled)
        session.voice.setPttToggleMode(prefs.voicePttToggleMode)
        voiceLiveCaptions.startObserving(scope, session.voice)
        session.updateVoiceProcessingSettings(prefs.loadVoiceProcessingSettings())
        session.setRlvaEnabled(prefs.rlvaEnabled)
        session.configureLovense(lovenseConfig.value)
        session.configureLslBridge(lslBridgeConfig.value)
        session.setRlvaOwnerVerificationMode(prefs.rlvaOwnerVerificationMode)
        session.setRlvaTrustedOwners(rlvaTrustedOwners.value)
        session.setRlvaTrustPolicy(rlvaTrustPolicy.value)
        ReactivePreloadingPolicy.bindPredictivePreloader(scope, effectivePredictivePreloading, predictivePreloader)
        val avatarPrefetchEnabled = combine(
            session.powerProfile,
            _worldTabActive,
            effectivePredictivePreloading,
        ) { profile, worldActive, predictivePreload ->
            profile.avatarPrefetchEnabled && worldActive && predictivePreload
        }.stateIn(
            scope,
            SharingStarted.Eagerly,
            session.powerProfile.value.avatarPrefetchEnabled &&
                _worldTabActive.value &&
                effectivePredictivePreloading.value,
        )
        backgroundCache.start()
        backgroundCache.startAvatarPrefetcher(
            sceneProvider = { if (session.state.value == ConnectionState.CONNECTED) session.scene else null },
            selfIdProvider = { session.selfId },
            hooks = AvatarPrefetchHooks(
                requestMesh = { meshes.request(it, highPriority = auroraSettings.value.progressiveAvatarStreaming) },
                requestMaterial = { materials.request(it) },
                peekMaterial = { materials.peek(it) },
                // Warm raw J2K into disk cache + lightweight 128px preview instead of decoding
                // full 512px RGBA8 bitmaps into JVM heap for off-screen avatars.
                requestTexture = { textures.requestMip(it, TextureFetcher.AVATAR_PRELOAD_MIP_DIM) },
                requestSculpt = { sculpts.request(it) },
                requestAnim = { animations.request(it) },
            ),
            enabled = avatarPrefetchEnabled,
            maxAvatars = avatarPrefetchMaxAvatars,
        )
        try {
            worldInput.refreshConnectedGamepads()
        } catch (t: Throwable) {
            val _ = bugReporter.captureException(
                throwable = t,
                title = "Gamepad input init failed",
            )
        }
        connectivityObserver?.refreshNow()
        renderBackendProbeJob = refreshRenderBackendCapabilityAsync()
        bugReporter.networkOnlineProvider = { networkMonitor.isOnline.value }
        bugReporter.contextProvider = {
            val worldStats = latestWorldStats.value
            AutoBugReporter.SessionContextSnapshot(
                gridName = Grid.byKey(prefs.gridKey, customGrids.value).label,
                avatarName = session.selfName?.takeIf { it.isNotBlank() } ?: "—",
                regionName = session.region.value?.name ?: "—",
                connectionState = session.state.value.name,
                currentScreen = activeMoreSubscreen.value ?: activeAppTab.value,
                layoutPack = layout.value,
                palette = palette.value,
                telemetryLines = errorRecoveryManager.telemetryLogs.value.take(20).map {
                    "[${it.code}] ${it.category}: ${it.message}"
                },
                thermalGovernor = worldStats.thermalGovernor,
                simTelemetry = session.simTelemetry.value.takeIf { it.hasLiveSample },
                assetTelemetry = assetPipelineTelemetrySnapshot(),
                networkTelemetry = networkTelemetrySnapshot(),
                gpuTextureEvictions = worldStats.gpuTextureEvictions,
                gpuTextureEvictedBytes = worldStats.gpuTextureEvictedBytes,
            )
        }
        // Automatically capture breadcrumbs, flush on login & connectivity recovery, and rebind active UDP/Caps transport.
        scope.launch {
            var wasOnline = networkMonitor.isOnline.value
            networkMonitor.isOnline.collect { online ->
                if (online && !wasOnline) {
                    bugReporter.recordBreadcrumb("network", "Connectivity restored")
                    bugReporter.onConnectivityRestored()
                } else if (!online && wasOnline) {
                    bugReporter.recordBreadcrumb("network", "Connectivity lost")
                }
                wasOnline = online
            }
        }
        val probePrimaryAndCompanionsAfterHandover: suspend () -> Unit = {
            coroutineScope {
                if (isPrimarySessionRecoveryEligible(session.state.value)) {
                    val _ = launch {
                        try {
                            session.probeOrReconnectAfterHandover()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Isolate primary recovery failures so companion sessions still probe.
                        }
                    }
                }
                val _ = launch {
                    companionSessionManager.probeOrReconnectAfterHandover()
                }
            }
        }
        val dozeExitCoordinator = DozeExitRecoveryCoordinator(
            scope = scope,
            connectionStateProvider = {
                resolveEffectiveKeepaliveConnectionState(
                    primaryState = session.state.value,
                    companionState = companionSessionManager.effectiveConnectionState(),
                )
            },
            wakeAutoReconnect = {
                autoReconnectController.wakeScheduledBackoff()
                companionSessionManager.wakeScheduledAutoReconnects()
            },
            withWakeLock = { reason, timeoutMs, block ->
                powerAndWifiLocks.withWakeLock(reason, timeoutMs) {
                    block()
                }
            },
            probeSession = probePrimaryAndCompanionsAfterHandover,
            onDozeExitBreadcrumb = { st ->
                bugReporter.recordBreadcrumb(
                    "power",
                    "Doze exit detected (state=${st.name}); waking reconnect and recovering circuit, voice, and parcel audio",
                )
            },
            isOnlineProvider = { networkMonitor.isOnline.value },
            onEvictHttpConnections = { evictAllHttpIdleConnections() },
            onVoiceHandover = {
                if (isPrimarySessionRecoveryEligible(session.state.value)) {
                    session.voice.onNetworkHandover()
                }
            },
            onParcelAudioReconnect = {
                if (isPrimarySessionRecoveryEligible(session.state.value)) {
                    withContext(Dispatchers.Main) {
                        parcelAudio.reconnectActiveStreams()
                    }
                }
            },
        )
        connectivityObserver?.onDozeExit = { dozeExitCoordinator.onDozeExited() }
        registerExactAlarmPermissionReceiver()
        val _ = scope.launch {
            kotlinx.coroutines.flow.combine(
                kotlinx.coroutines.flow.combine(
                    session.state,
                    session.isAgentPaused,
                    networkMonitor.isOnline,
                    autoReconnectController.state,
                    session.inForeground,
                ) { state, paused, online, reconnectState, inForeground ->
                    PrimaryKeepaliveInputs(
                        state = state,
                        agentPaused = paused,
                        online = online,
                        autoReconnectState = reconnectState,
                        inForeground = inForeground,
                    )
                },
                companionSessionManager.companionAlts,
                companionSessionManager.companionAutoReconnectState,
            ) { primary, _, companionReconnectState ->
                val companionState = companionSessionManager.effectiveConnectionState()
                KeepaliveSyncInputs(
                    state = resolveEffectiveKeepaliveConnectionState(
                        primaryState = primary.state,
                        companionState = companionState,
                    ),
                    agentPaused = resolveKeepaliveAgentPaused(
                        primaryState = primary.state,
                        primaryAgentPaused = primary.agentPaused,
                        companionState = companionState,
                        companionsAllPaused = companionSessionManager.areAllConnectedSessionsPaused(),
                    ),
                    online = primary.online,
                    autoReconnectState = resolveEffectiveAutoReconnectState(
                        primaryState = primary.autoReconnectState,
                        companionState = companionReconnectState,
                    ),
                    inForeground = primary.inForeground,
                )
            }.distinctUntilChanged().collect { inputs ->
                val _ = syncBackgroundPauseWakeLockForState(
                    state = inputs.state,
                    inForeground = inputs.inForeground,
                    agentPaused = inputs.agentPaused,
                    isOnline = inputs.online,
                    currentlyHeld = powerAndWifiLocks.isWakeLockReasonHeld(BACKGROUND_PAUSE_WAKE_LOCK_REASON),
                    locks = powerAndWifiLocks,
                )
                backgroundKeepaliveScheduler.sync(
                    state = inputs.state,
                    agentPaused = inputs.agentPaused,
                    online = inputs.online,
                    autoReconnectState = inputs.autoReconnectState,
                    inForeground = inputs.inForeground,
                )
            }
        }
        NetworkHandoverCoordinator(
            scope = scope,
            networkMonitor = networkMonitor,
            connectionStateProvider = {
                resolveEffectiveKeepaliveConnectionState(
                    primaryState = session.state.value,
                    companionState = companionSessionManager.effectiveConnectionState(),
                )
            },
            onHandoverBreadcrumb = { gen, st ->
                if (st == ConnectionState.CONNECTED) {
                    bugReporter.recordBreadcrumb(
                        "network",
                        "Network handover (gen=$gen); probing active transport, voice, and parcel audio",
                    )
                } else if (st == ConnectionState.RECONNECTING) {
                    bugReporter.recordBreadcrumb(
                        "network",
                        "Network restored while reconnecting (gen=$gen); probing transport",
                    )
                }
            },
            withWakeLock = { reason, block ->
                powerAndWifiLocks.withWakeLock(reason) {
                    block()
                }
            },
            onEvictHttpConnections = { evictAllHttpIdleConnections() },
            probeOrReconnect = probePrimaryAndCompanionsAfterHandover,
            rebindTransport = probePrimaryAndCompanionsAfterHandover,
            onVoiceHandover = {
                if (isPrimarySessionRecoveryEligible(session.state.value)) {
                    session.voice.onNetworkHandover()
                }
            },
            onParcelAudioReconnect = {
                if (isPrimarySessionRecoveryEligible(session.state.value)) {
                    withContext(Dispatchers.Main) {
                        parcelAudio.reconnectActiveStreams()
                    }
                }
            },
        ).start()
        try {
            backgroundNotifications.start()
            mcpApprovalNotifications.start()
        } catch (t: Throwable) {
            val _ = bugReporter.captureException(
                throwable = t,
                title = "Background notification init failed",
            )
        }
        foregroundAlertRouter.start()
        startGroupNoticeChatLogging()
        startRadarPresenceAlertRouting()
        bindForegroundLifecycle(scope, appInForeground, session)
        applyPocketModeRuntime(_pocketModeEnabled.value)
        scope.launch {
            kotlinx.coroutines.flow.combine(
                networkMonitor.isMetered,
                cellularDataSaverMode,
                cellularDataSaverPreset,
            ) { metered, mode, preset ->
                Triple(metered, mode, preset)
            }.collect { (metered, _, _) ->
                syncCellularDataSaverRuntime()
                val bytes = meteredTrafficTracker.sample(isMeteredNow = metered)
                _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                    meteredSessionBytes = bytes,
                    budgetMb = cellularDataBudgetMb.value,
                )
            }
        }
        scope.launch {
            runMeteredTrafficPollingScheduler(
                isMetered = networkMonitor.isMetered,
                connectionState = session.state,
                appInForeground = appInForeground,
                budgetMb = cellularDataBudgetMb,
                foregroundIntervalMs = METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS,
                backgroundIntervalMs = METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS,
            ) {
                val bytes = meteredTrafficTracker.sample(isMeteredNow = true)
                _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
                    meteredSessionBytes = bytes,
                    budgetMb = cellularDataBudgetMb.value,
                )
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                session.state,
                session.teleportSession,
            ) { connState, tp ->
                val teleportLoading = tp != null &&
                    tp.active &&
                    (
                        tp.phase == TeleportPhase.INITIATING ||
                            tp.phase == TeleportPhase.CONTACTING ||
                            tp.phase == TeleportPhase.PREPARING ||
                            tp.phase == TeleportPhase.ARRIVING
                        )
                val isLoading = connState == ConnectionState.CONNECTING ||
                    connState == ConnectionState.RECONNECTING ||
                    teleportLoading
                val interactive = connState == ConnectionState.CONNECTED && !isLoading
                isLoading to interactive
            }.collect { (isLoading, interactive) ->
                displayPowerMonitor.reportGameState(
                    isLoading = isLoading,
                    interactive = interactive,
                )
            }
        }
        hoverSyncDebouncer.observeSession(session)
        scope.launch {
            var lastRegionHandle: Long? = null
            session.region.collect { region ->
                val handle = region?.handle
                if (handle != null && lastRegionHandle != null && handle != lastRegionHandle) {
                    val _ = assetBlacklistStore.clearTemporary()
                    griefGuard.onSessionOrRegionReset()
                }
                lastRegionHandle = handle
            }
        }
        scope.launch {
            val networkTransportFlow = networkMonitor.networkTransport
                ?: MutableStateFlow(NetworkTransport.NONE)
            val deviceContextFlow = kotlinx.coroutines.flow.combine(
                bluetoothAudioMonitor.state,
                networkMonitor.isOnline,
                networkMonitor.isMetered,
                networkMonitor.networkGeneration,
                networkTransportFlow,
            ) { btState, isOnline, isMetered, _, transport ->
                val effectiveTransport = when {
                    !isOnline -> NetworkTransport.NONE
                    transport != NetworkTransport.NONE -> transport
                    isMetered -> NetworkTransport.CELLULAR
                    else -> NetworkTransport.WIFI
                }
                btState to effectiveTransport
            }
            val localClockFlow = kotlinx.coroutines.flow.flow {
                while (true) {
                    val now = java.time.ZonedDateTime.now()
                    emit((now.hour * 60 + now.minute) to now.dayOfWeek.value)
                    val delayMs = ((60 - now.second) * 1_000L - (now.nano / 1_000_000L)).coerceAtLeast(1_000L)
                    kotlinx.coroutines.delay(delayMs)
                }
            }.distinctUntilChanged()
            val socialContextFlow = kotlinx.coroutines.flow.combine(
                session.nearby,
                session.friends,
                contactSetState,
                localClockFlow,
            ) { nearbyAvatars, friendsList, contactSets, (minuteOfDay, dayOfWeek) ->
                Triple(nearbyAvatars to friendsList, contactSets, minuteOfDay to dayOfWeek)
            }
            val sessionContextFlow = kotlinx.coroutines.flow.combine(
                session.region,
                session.parcel,
                displayPowerMonitor.telemetry,
                appInForeground,
                activeGridCacheKey,
            ) { region, parcel, telemetry, inForeground, gridScope ->
                buildAutomationContextSnapshot(
                    regionName = region?.name,
                    regionHandle = region?.handle,
                    regionAccess = region?.access,
                    parcelLocalId = parcel?.localId,
                    parcelName = parcel?.name,
                    powerState = telemetry.powerState,
                    appInForeground = inForeground,
                    gridScope = gridScope,
                )
            }
            kotlinx.coroutines.flow.combine(
                sessionContextFlow,
                socialContextFlow,
                deviceContextFlow,
                carModeMonitor.state,
            ) { base, (socialPair, contactSets, clockPair), (btState, transport), carModeState ->
                val (nearbyAvatars, friendsList) = socialPair
                val (minuteOfDay, dayOfWeek) = clockPair
                val enriched = buildAutomationContextSnapshot(
                    regionName = base.regionName,
                    regionHandle = base.regionHandle,
                    regionAccess = null,
                    parcelLocalId = base.parcelLocalId,
                    parcelName = base.parcelName,
                    appInForeground = base.appInForeground,
                    gridScope = base.gridScope,
                    nearbyAvatars = nearbyAvatars,
                    friends = friendsList,
                    contactSetState = contactSets,
                    localMinuteOfDay = minuteOfDay,
                    localDayOfWeek = dayOfWeek,
                )
                base.copy(
                    bluetoothAudioConnected = btState.connected,
                    bluetoothAudioDeviceLabel = btState.deviceLabel,
                    networkTransport = transport,
                    carModeActive = carModeState.active,
                    nearbyAvatarCount = enriched.nearbyAvatarCount,
                    nearbyFriendIds = enriched.nearbyFriendIds,
                    nearbyFriendNames = enriched.nearbyFriendNames,
                    onlineFriendIds = enriched.onlineFriendIds,
                    onlineFriendNames = enriched.onlineFriendNames,
                    nearbyContactSetIds = enriched.nearbyContactSetIds,
                    onlineContactSetIds = enriched.onlineContactSetIds,
                    nearbyContactSetMemberIds = enriched.nearbyContactSetMemberIds,
                    onlineContactSetMemberIds = enriched.onlineContactSetMemberIds,
                    localMinuteOfDay = enriched.localMinuteOfDay,
                    localDayOfWeek = enriched.localDayOfWeek,
                )
            }.collect { snapshot ->
                automationRuleEngine.onContextChanged(snapshot)
            }
        }
        hapticsController.attachObservers(scope, session, displayPowerMonitor)
        danceDeckController.attachObservers(scope, session)
        scope.launch {
            parcelAudio.state.collect { audioState ->
                performanceDeckController.onParcelAudioStateChanged(audioState)
            }
        }
        scope.launch {
            displayPowerMonitor.externalDisplays.collect { displays ->
                _externalPresentationState.update { current ->
                    ExternalPresentationPolicy.onAvailableDisplaysChanged(current, displays)
                }
            }
        }
        scope.launch {
            quickRoutineStatus.collect { status ->
                mcpController.onRoutineStatusUpdated(status)
            }
        }
        scope.launch {
            session.mapServerUrl.collect { mapServerUrl ->
                streamingCache.updateImageHostPolicy(
                    CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                        mapServerUrl = mapServerUrl,
                        endpointPolicy = activeEndpointPolicy.get(),
                    ),
                )
            }
        }
        scope.launch {
            session.isAgentPaused.collect { paused ->
                syncPowerWifiLock(agentPaused = paused)
            }
        }
        scope.launch {
            session.voice.voiceContinuityActive.collect { active ->
                syncPowerWifiLock(voiceContinuityActive = active)
            }
        }
        scope.launch {
            session.appearanceDraftResetRevision.drop(1).collect {
                val sid = session.selfId
                appearanceDraft.reset(selfId = sid, appearance = session.scene.avatarAppearance(sid))
                appearanceBomPreview.clearAll()
            }
        }
        scope.launch {
            session.appearanceDraftSlotInvalidations.collect { invalidation ->
                val sid = session.selfId
                appearanceDraft.invalidateSlots(
                    slots = invalidation.slots,
                    selfId = sid,
                    appearance = session.scene.avatarAppearance(sid),
                    itemIds = invalidation.itemIds,
                )
                for (slot in invalidation.slots) {
                    appearanceBomPreview.clearForWearableType(slot, recompositeRemainingDirty = true)
                }
            }
        }
        scope.launch {
            var previousSyncState: AppearanceSyncState = session.appearanceSyncState.value
            session.appearanceSyncState.collect { syncState ->
                val wasActive = previousSyncState.isActive
                previousSyncState = syncState
                if (syncState is AppearanceSyncState.Idle && !wasActive) {
                    return@collect
                }
                val wornShape = session.wornWearables.value[WearableType.SHAPE]?.lastOrNull()
                appearanceDraft.onSyncStateChanged(
                    syncState = syncState,
                    shapeItemId = wornShape?.itemId,
                    shapeName = wornShape?.name,
                    ownerId = session.selfId,
                )
            }
        }
        scope.launch {
            session.scene.appearanceRevision.collect {
                val sid = session.selfId
                appearanceDraft.onAppearanceUpdate(sid, session.scene.avatarAppearance(sid))
            }
        }
        scope.launch {
            // Level-triggered, not edge-triggered: re-evaluate the flush on every
            // input that can make a queued entry ready (capabilities settling or
            // arriving, connection state, queue contents, connectivity return).
            // The previous capabilitiesSettled-only collector dropped its one
            // emission whenever the CONNECTED gate was closed at that instant,
            // caps landed after the settled flag, or a flush attempt failed --
            // stranding queued group chat with no further trigger to launch its
            // ChatSessionRequest on reconnect (Publish #615).
            combine(
                session.capabilitiesSettled,
                session.state,
                session.capabilities,
                outboundChatQueue.pendingMessages,
                networkMonitor.isOnline,
            ) { settled, state, _capabilities, pending, _online ->
                settled && state == ConnectionState.CONNECTED && pending.isNotEmpty()
            }.collect { shouldFlush ->
                if (shouldFlush) {
                    try {
                        val _ = flushOutboundChatQueueOnConnect()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        // A failed flush must not kill this collector: the next
                        // input change re-triggers the flush.
                        bugReporter.recordBreadcrumb(
                            "chat",
                            "Outbound chat flush failed: ${t.javaClass.simpleName}",
                        )
                    }
                }
            }
        }
        scope.launch {
            session.readyGroupSessions.collect { readyGroups ->
                if (readyGroups.isNotEmpty() && session.capabilitiesSettled.value && session.state.value == ConnectionState.CONNECTED) {
                    val _ = flushOutboundChatQueueOnConnect()
                }
            }
        }
        scope.launch {
            combine(
                session.capabilitiesSettled,
                session.state,
                session.capabilities.map { it["UpdateAgentLanguage"]?.takeIf(String::isNotBlank) },
            ) { settled, state, capUrl ->
                if (settled && state == ConnectionState.CONNECTED) capUrl else null
            }.distinctUntilChanged().collect { capUrl ->
                if (capUrl != null) {
                    syncAgentLanguageToSession()
                }
            }
        }
        scope.launch {
            combine(session.state, networkMonitor.isOnline) { state, isOnline ->
                state to isOnline
            }.distinctUntilChanged().collect { (state, isOnline) ->
                val _ = syncReconnectWakeLockForState(
                    state = state,
                    isOnline = isOnline,
                    currentlyHeld = powerAndWifiLocks.isWakeLockReasonHeld(SESSION_RECONNECTING_WAKE_LOCK_REASON),
                    locks = powerAndWifiLocks,
                )
            }
        }
        scope.launch {
            var seenNonDisconnectedState = false
            session.state.collect { st ->
                try {
                    if (st != ConnectionState.DISCONNECTED) {
                        seenNonDisconnectedState = true
                    }
                    bugReporter.recordBreadcrumb("session", "Connection state -> ${st.name}")
                    if (st != ConnectionState.DISCONNECTED) {
                        syncPowerWifiLock(state = st)
                    }
                    if (st == ConnectionState.CONNECTING) {
                        groupChatHydratedForSession.set(false)
                        connectivityObserver?.start()
                        syncForegroundService()
                    }
                    if (st == ConnectionState.RECONNECTING) {
                        connectivityObserver?.start()
                        syncForegroundService(statusOverride = "Reconnecting…")
                    }
                    if (st == ConnectionState.CONNECTED) {
                        connectivityObserver?.start()
                        wasConnected = true
                        userInitiatedLogout = false
                        lastDisconnectWasKick = false
                        autoReconnectController.cancel()
                        _observedConnected.value = true
                        lastDisconnectNotice.value = null
                        bugReporter.onLoginCompleted()
                        val selfId = session.selfId
                        appearanceDraft.bindSelfId(selfId, session.scene.avatarAppearance(selfId))
                        if (selfId != null) {
                            multiHudPersistence.bindAndHydrate(
                                avatarId = selfId,
                                gridScope = prefs.activeGridCacheKey,
                            )
                            _hudTapMacros.value = multiHudState.hudTapMacros
                            val serverHover = session.scene.avatarAppearance(selfId)?.hoverHeight?.z
                                ?.takeIf { it.isFinite() }
                                ?.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT)
                                ?: 0f
                            localHoverHeight.value = if (kotlin.math.abs(serverHover) < 0.004f) 0f else serverHover
                        }
                        val accountKey = activeAccountKey()
                        val legacyAccount = legacyActiveAccountKey()
                        chatDrafts.bindAccount(accountKey)
                        chatSentHistory.bindAccount(accountKey)
                        dismissedImThreads.bindAccount(accountKey)
                        chatNavigationState.bindAccount(accountKey)
                        lindenLedger.bindAccount(accountKey)
                        performanceDeckController.bindAccount(accountKey)
                        hopItineraryController.bindAccount(accountKey)
                        landWatchdog.bindAccount(accountKey, gridScope = activeGridCacheKey.value)
                        parcelAudio.bindAccountScope(accountKey)
                        pinnedOutfitIds.value = outfitLookbookStore.loadPinnedIds(accountKey)
                        outfitTagsByFolder.value = outfitLookbookStore.loadOutfitTags(accountKey)
                        outfitColorsByFolder.value = outfitLookbookStore.loadOutfitDominantColors(accountKey)
                        outfitWearHistoryByFolder.value = outfitLookbookStore.loadOutfitWearHistory(accountKey)
                        contactSetState.value = prefs.loadContactSets(accountKey)
                        val loadedVipIds = prefs.loadVipFriendIds(accountKey)
                        vipFriendIds.value = loadedVipIds
                        session.setVipFriendIds(loadedVipIds)
                        hydrateRecentPeopleForAccount(accountKey)
                        aoProfile.value = prefs.loadAoProfile(accountKey, legacyAccount)
                        assetBlacklistStore.loadPermanent(
                            entries = prefs.loadAssetBlacklist(accountKey, legacyAccount),
                            clearTemporary = true,
                            selfAvatarId = session.selfId,
                        )
                        mediaDomainFilterStore.loadPermanent(
                            rules = prefs.loadMediaFilterRules(accountKey, legacyAccount),
                            clearSession = true,
                        )
                        griefGuard.onSessionOrRegionReset()
                        griefPanicShieldController.reset()
                        safeArrivalOverrideController.reset()
                        crowdDietController.clear()
                        preTeleportReadinessCoordinator.cancel()
                        syncForegroundService()
                        flushPendingInboundActionsOnConnect()
                        val _ = flushOutboundChatQueueOnConnect()
                        loadPendingOutboxOnConnect(accountKey)
                        chatHydrationJob?.cancel()
                        session.setServerDmSyncEnabled(serverDmHistorySyncEnabled.value)
                        if (selfId != null) {
                            loadRoleplayPersonasForAvatar(selfId)
                        }
                        if (chatLogsEnabled.value && selfId != null) {
                            launchLocalChatHistoryHydration(
                                accountKey = accountKey,
                                legacyAccount = legacyAccount,
                                selfId = selfId,
                                includeGroupChat = !groupChatHydratedForSession.get(),
                            )
                        }
                    }
                    if (st == ConnectionState.DISCONNECTED) {
                        clearConnectedOutboxUiState()
                        safeArrivalOverrideController.reset()
                        crowdDietController.clear()
                        preTeleportReadinessCoordinator.cancel()
                        shortcutOutfitEquipCoordinator.cancelPending()
                        eventReadyKitCoordinator.cancelActive()
                        chatHydrationJob?.cancel()
                        chatHydrationJob = null
                        groupChatHydratedForSession.set(false)
                        session.clearHistoricalChat()
                        errorRecoveryManager.clearActiveError()
                        // This collector can lag a fast disconnect/reconnect: if a
                        // new session is already connecting/connected, this
                        // DISCONNECTED emission is superseded and must not drain
                        // the queue the new session is about to flush, nor start
                        // a competing auto-reconnect.
                        val kickedDisconnect = isKickDisconnect(
                            hostLastDisconnectWasKick = lastDisconnectWasKick,
                            sessionLastDisconnectWasKick = session.lastDisconnectWasKick,
                        )
                        val supersededByReconnect = session.state.value != ConnectionState.DISCONNECTED
                        val reconnectAlreadyScheduled =
                            !supersededByReconnect &&
                                isAutoReconnectActive() &&
                                userWantsConnected &&
                                autoReconnect.value &&
                                !userInitiatedLogout &&
                                !kickedDisconnect
                        val canStartAutoReconnect =
                            !supersededByReconnect &&
                                wasConnected &&
                                userWantsConnected &&
                                autoReconnect.value &&
                                !userInitiatedLogout &&
                                !kickedDisconnect &&
                                canAutoReconnect()
                        val willAutoReconnect =
                            supersededByReconnect || reconnectAlreadyScheduled || canStartAutoReconnect
                        syncPowerWifiLock(
                            state = st,
                            autoReconnectActive = willAutoReconnect,
                        )
                        val drainedQueuedIds = if (!willAutoReconnect) {
                            if (seenNonDisconnectedState && !userInitiatedLogout) {
                                val logoffEpochSec = (System.currentTimeMillis() / 1000L).coerceAtLeast(1L)
                                prefs.setLastLogoffEpochSec(activeAccountKey(), logoffEpochSec)
                            }
                            val drained = if (userInitiatedLogout) {
                                outboundChatQueue.clear()
                                emptyList()
                            } else if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                                outboundChatQueue.drainAllIf { session.state.value == ConnectionState.DISCONNECTED }.map { it.clientId }
                            } else {
                                emptyList()
                            }
                            if (seenNonDisconnectedState || ViewerService.isRunning) {
                                stopViewerService()
                            }
                            drained
                        } else {
                            if (SessionLifecycleTracker.shouldStopService(st, willAutoReconnect, explicitDisconnect = userInitiatedLogout)) {
                                stopSessionForegroundService()
                            }
                            emptyList()
                        }
                        val wasUserInitiatedLogout = userInitiatedLogout
                        userInitiatedLogout = false
                        lastDisconnectWasKick = false
                        // Recheck supersession here, not only at handler entry: this
                        // collector can lag a fast disconnect/reconnect, and clearing
                        // transient/account state after the new session is already
                        // connecting/connected would wipe state the CONNECTED handler
                        // just loaded (e.g. aoProfile -> default disabled AO) with no
                        // later reload to restore it. If the reconnect fails, the next
                        // DISCONNECTED emission runs this cleanup then.
                        if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                            hoverSyncDebouncer.cancel()
                            localHoverHeight.value = 0f
                            appearanceDraft.reset(selfId = null, appearance = null)
                            appearanceBomPreview.clearAll()
                            pendingTeleportPrompt.value = null
                            pendingCrossGridReminderTeleport.value = null
                            pendingMapDestination.value = null
                            pendingChatCommandPrompt.value = null
                            pendingRoutineTrigger.value = null
                            groupInspectorJob?.cancel()
                            groupInspectorState.value = null
                            parcelInspectorJob?.cancel()
                            parcelInspectorState.value = null
                            pendingAgentActionPrompt.value = null
                            pendingObjectImInfo.value = null
                            experienceInspectorJob?.cancel()
                            experienceInspectorState.value = null
                            classifiedInspectorJob?.cancel()
                            classifiedInspectorState.value = null
                            eventInspectorJob?.cancel()
                            eventInspectorState.value = null
                            pendingUnsupportedUriNotice.value = null
                            paymentTarget.value = null
                            inventoryShareTarget.value = null
                            pendingChatDropPayload.value = null
                            inventoryShareFeedback.value = null
                            abuseReportTarget.value = null
                            groupTarget.value = null
                            conferenceTarget.value = null
                            groupNoticeTarget.value = null
                            peopleHubTab.value = null
                            notificationDrawerOpen.value = false
                            placesDrawerOpen.value = false
                            pendingMapRegionQuery.value = null
                            mcpPolicy.resetSessionState(
                                reason = if (willAutoReconnect) "disconnect_reconnecting" else "disconnect",
                                clearAuditLog = !willAutoReconnect,
                            )
                            mcpApprovalNotifications.cancelForSessionReset()
                            roleplayController.resetSessionState()
                        }
                        if (!willAutoReconnect) {
                            if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                                session.clearVoiceContinuity()
                                parcelAudio.clearReconnectMediaContinuity()
                            }
                            if (wasUserInitiatedLogout) {
                                if (seenNonDisconnectedState) {
                                    clearSessionTransientState(userInitiated = false)
                                } else {
                                    clearSessionNotifications()
                                }
                            } else {
                                backgroundNotifications.failTrackedDirectRepliesAfter(drainedQueuedIds) {
                                    if (seenNonDisconnectedState) {
                                        clearSessionTransientState(userInitiated = false)
                                    } else {
                                        clearSessionNotifications()
                                    }
                                }
                            }
                        }
                        uiSoundPolicy.resetCooldowns()
                        if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                            silencedIncomingCallId.value = null
                            incomingCallRingtone.stop()
                            VoiceCallNotifications.dismissIncomingCall(app)
                        }
                        if (seenNonDisconnectedState && session.state.value == ConnectionState.DISCONNECTED) {
                            subViews.reset()
                            boxUnpackCoordinator.reset()
                            tryOnSandboxController.clear()
                            crowdDietController.clear()
                            _activeAssetUpload.value = null
                            miniMapState.update {
                                it.copy(
                                    activeWaypoint = null,
                                    panOffsetX = 0f,
                                    panOffsetY = 0f,
                                    trackedAvatarId = null,
                                )
                            }
                            if (miniMapTrackingBeaconOwned) {
                                miniMapTrackingBeaconOwned = false
                                activeBeacon.value = null
                            }
                            clearAccountScopedState()
                            sharedRenderPool.clear()
                        }
                        if (canStartAutoReconnect) {
                            scheduleAutoReconnect()
                            syncForegroundService(
                                statusOverride = "Reconnecting…",
                                autoReconnectActive = willAutoReconnect,
                            )
                        } else if (!willAutoReconnect && seenNonDisconnectedState) {
                            syncActiveGridSelection()
                        }
                        wasConnected = false
                        _observedConnected.value = false
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    bugReporter.recordBreadcrumb(
                        "session",
                        "Connection state handler failed for ${st.name}: ${t.javaClass.simpleName}",
                    )
                }
                _sessionStateCollectorProcessedCount.value += 1L
            }
        }
        // Synchronize UI hover sliders and persisted preference to authoritative server
        // AvatarAppearance.hoverHeight.z whenever no local hover override is pending.
        scope.launch {
            session.authoritativeSelfHoverHeight.collect { update ->
                val (_, serverHoverZ) = update ?: return@collect
                if (!session.hasPendingHoverHeightOverride) {
                    val clamped = serverHoverZ.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT)
                    val snapped = if (kotlin.math.abs(clamped) < 0.004f) 0f else clamped
                    session.selfId?.let { prefs.setAvatarHoverHeight(it, snapped) }
                    localHoverHeight.value = snapped
                }
            }
        }
        // Clear any floating Mini-Map waypoint beacon whenever session autopilot returns to Idle
        // (arrival, manual movement, sit, teleport, disconnect, or /stop).
        scope.launch {
            session.autoPilot.collect { ap ->
                if (ap is AutoPilotState.Idle && miniMapState.value.activeWaypoint != null) {
                    miniMapState.update { it.copy(activeWaypoint = null) }
                }
            }
        }
        // Restore persisted Away/Busy, auto-away, and granular auto-response settings into ViewerSession.
        session.updatePresenceConfig(
            PresenceConfig(
                status = PresenceStatus.ONLINE,
                awayMessage = prefs.awayMessage,
                busyMessage = prefs.busyMessage,
                busyAutoDeclineTp = prefs.busyAutoDeclineTp,
                autoAcceptFriendTp = prefs.autoAcceptFriendTp,
                busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDecline,
                busyAutoDeclineInventory = prefs.busyAutoDeclineInventory,
                autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSeconds,
                autoAwayOnBackground = prefs.autoAwayOnBackground,
                autoResponseEnabled = prefs.autoResponseEnabled,
                autoResponseMessage = prefs.autoResponseMessage,
                autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabled,
                autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessage,
                autoResponseMutedEnabled = prefs.autoResponseMutedEnabled,
                autoResponseMutedMessage = prefs.autoResponseMutedMessage,
                vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReply,
            ),
        )
        session.setVipFriendIds(vipFriendIds.value)
        session.animFetcher = animations
        // Delegate local chat typing animation to client AO TYPING slot when enabled and active.
        syncTypingSettingsToSession()
        session.typingAnimationOverrideProvider = {
            val profile = aoProfile.value
            if (profile.enabled && !aoRuntime.value.yieldedToHudAo) {
                val typingAnims = profile.activeSet().animationsFor(AoSlot.TYPING)
                typingAnims.getOrNull(selectedAoIndexForSlot(AoSlot.TYPING))?.assetId
                    ?: typingAnims.firstOrNull()?.assetId
            } else {
                null
            }
        }
        // Drive built-in client-side Animation Overrider whenever locomotion, region, simulator
        // animation epoch, HUD/world animation sources, local attachments, or AO profile changes.
        // On disconnects, local teleports, or simulator handoffs, invalidate stale simulator
        // playback tracking without sending a stop packet to the old or disconnected simulator.
        scope.launch {
            var lastRegionHandle: Long? = null
            var lastAnimationEpoch: Long? = null
            var wasConnected = false
            val connectionAndSimulatorFlow = combine(
                session.state,
                session.region,
                session.simulatorAnimationEpoch,
            ) { st, region, animationEpoch -> Triple(st, region?.handle, animationEpoch) }
            val simulatorAnimationInputsFlow = combine(
                session.selfAnimationSources,
                session.selfActiveAnimations,
            ) { _, activeAnims -> activeAnims }
            val aoInputsFlow = combine(
                session.locomotion,
                _aoMouselookActive,
                aoProfile,
                simulatorAnimationInputsFlow,
                session.scene.selfAttachmentRevision,
            ) { _, _, _, _, selfAttachmentRevision -> selfAttachmentRevision }
            combine(connectionAndSimulatorFlow, aoInputsFlow) { simState, _ -> simState }
                .collect { (st, regionHandle, animationEpoch) ->
                    if (st == ConnectionState.CONNECTED) {
                        val regionChanged =
                            regionHandle != null && regionHandle != 0L && lastRegionHandle != null && regionHandle != lastRegionHandle
                        val epochAdvanced = lastAnimationEpoch != null && animationEpoch != lastAnimationEpoch
                        if (regionChanged || epochAdvanced) {
                            synchronized(aoLock) {
                                aoController.invalidateSimulatorState()
                            }
                        }
                        if (regionChanged) {
                            clearSessionLocalPreviewBindings()
                            handlePoseStandRegionChanged()
                        }
                        if (regionHandle != null && regionHandle != 0L) {
                            lastRegionHandle = regionHandle
                        }
                        lastAnimationEpoch = animationEpoch
                        wasConnected = true
                        evaluateAoNowInternal(allowManualStopRestart = false)
                    } else {
                        if (wasConnected) {
                            handlePoseStandDisconnected()
                        }
                        wasConnected = false
                        lastRegionHandle = null
                        lastAnimationEpoch = null
                        synchronized(aoLock) {
                            aoController.invalidateSimulatorState()
                            if (aoRuntime.value.playingAssetId != null || aoRuntime.value.playingName != null) {
                                aoRuntime.value = aoRuntime.value.copy(
                                    playingAssetId = null,
                                    playingName = null,
                                )
                            }
                        }
                    }
                }
        }
        // Event-driven per-slot cycling scheduler: wakes only when connected, foregrounded, enabled,
        // not yielded/suppressed, and the active slot has cycling enabled with at least two animations.
        scope.launch {
            runAoSlotCycleScheduler(
                connectionState = session.state,
                powerProfile = session.powerProfile,
                aoProfile = aoProfile,
                locomotion = session.locomotion,
                aoRuntime = aoRuntime,
                mouselookActive = _aoMouselookActive,
                remainingDelayMs = { slot, _ ->
                    synchronized(aoLock) {
                        aoController.remainingSlotCycleMs(aoProfile.value.activeSet(), slot, System.currentTimeMillis())
                    }
                },
            ) {
                if (session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled && !aoRuntime.value.yieldedToHudAo) {
                    evaluateAoNow()
                }
            }
        }
        // Route live incoming simulator alerts and LoadURL records to toasts, modal dialogs, and sound cues.
        scope.launch {
            session.liveNotifications.collect { record ->
                notificationPresentation.onLiveNotification(record)
            }
        }
        // Emit floating friend presence toasts and play FRIEND_ONLINE chime after initial roster load.
        scope.launch {
            var initialized = false
            var prevOnline = emptyMap<UUID, Boolean?>()
            session.friends.collect { friends ->
                if (session.state.value == ConnectionState.CONNECTED) {
                    scheduleAppSearchFriendsSync(friends = friends)
                }
                if (friends.isEmpty()) {
                    if (session.state.value == ConnectionState.DISCONNECTED) {
                        initialized = false
                        prevOnline = emptyMap()
                    }
                    return@collect
                }
                if (!initialized) {
                    initialized = true
                    prevOnline = friends.associate { it.id to it.online }
                    return@collect
                }
                val muted = session.mutedIds.value
                val activeContactSets = contactSetState.value
                val newlyOnline = friends.filter { f ->
                    f.online == true && prevOnline[f.id] != true
                }
                val newlyOffline = friends.filter { f ->
                    f.online == false && prevOnline[f.id] == true
                }
                prevOnline = friends.associate { it.id to it.online }
                if (newlyOnline.isEmpty() && newlyOffline.isEmpty()) return@collect

                val toastEnabled = friendPresenceToast.value
                val localChatEnabled = friendPresenceLocalChat.value
                val soundEnabled = friendPresenceSound.value
                val doNotDisturb = session.doNotDisturb.value

                val now = System.currentTimeMillis()
                val onlineBody = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_ONLINE))
                val offlineBody = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_OFFLINE))
                val fallbackName = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT))
                fun resolveDisplayName(friend: app.linkpoint.core.model.Friend): String {
                    val alias = ContactSets.aliasFor(activeContactSets, friend.id)
                    return alias
                        ?: friend.name?.trim()?.takeIf { it.isNotEmpty() }
                        ?: session.knownName(friend.id)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: fallbackName
                }

                fun emitPresenceToast(
                    friend: app.linkpoint.core.model.Friend,
                    displayName: String,
                    online: Boolean,
                ) {
                    val statusTag = if (online) {
                        NotificationRecord.FRIEND_PRESENCE_ONLINE
                    } else {
                        NotificationRecord.FRIEND_PRESENCE_OFFLINE
                    }
                    notificationPresentation.onLiveNotification(
                        NotificationRecord(
                            id = "friend_presence_${friend.id}_${statusTag}_$now",
                            category = NotificationCategory.ALERTS,
                            kind = NotificationKind.FRIEND_PRESENCE,
                            title = displayName,
                            body = if (online) onlineBody else offlineBody,
                            timestampMs = now,
                            status = NotificationStatus.UNREAD,
                            senderId = friend.id.toString(),
                            senderName = displayName,
                            referenceId = statusTag,
                        ),
                    )
                }

                var firstSoundFriendId: UUID? = null
                for (friend in newlyOnline) {
                    val decision = FriendPresenceAlertRouter.decide(
                        online = true,
                        isMuted = friend.id in muted,
                        contactSetOverride = ContactSets.presenceNotificationOverride(activeContactSets, friend.id),
                        toastEnabled = toastEnabled,
                        localChatEnabled = localChatEnabled,
                        soundEnabled = soundEnabled,
                        doNotDisturb = doNotDisturb,
                    )
                    if (!decision.anyDelivery) continue
                    val displayName = resolveDisplayName(friend)
                    if (decision.emitToast) {
                        emitPresenceToast(friend, displayName, online = true)
                    }
                    if (decision.appendLocalChat) {
                        session.appendSystemMessage(
                            FriendPresenceAlertRouter.formatLocalChatMessage(
                                displayName = displayName,
                                online = true,
                                onlineStatus = onlineBody,
                                offlineStatus = offlineBody,
                            ),
                        )
                    }
                    if (decision.playOnlineSound && firstSoundFriendId == null) {
                        firstSoundFriendId = friend.id
                    }
                }
                for (friend in newlyOffline) {
                    val decision = FriendPresenceAlertRouter.decide(
                        online = false,
                        isMuted = friend.id in muted,
                        contactSetOverride = ContactSets.presenceNotificationOverride(activeContactSets, friend.id),
                        toastEnabled = toastEnabled,
                        localChatEnabled = localChatEnabled,
                        soundEnabled = soundEnabled,
                        doNotDisturb = doNotDisturb,
                    )
                    if (!decision.anyDelivery) continue
                    val displayName = resolveDisplayName(friend)
                    if (decision.emitToast) {
                        emitPresenceToast(friend, displayName, online = false)
                    }
                    if (decision.appendLocalChat) {
                        session.appendSystemMessage(
                            FriendPresenceAlertRouter.formatLocalChatMessage(
                                displayName = displayName,
                                online = false,
                                onlineStatus = onlineBody,
                                offlineStatus = offlineBody,
                            ),
                        )
                    }
                }
                if (firstSoundFriendId != null) {
                    playUiSound(UiSoundEffect.FRIEND_ONLINE, senderId = firstSoundFriendId)
                }
            }
        }
        // Persist local chat & 1-to-1 IMs into per-account app-private transcripts.
        scope.launch(Dispatchers.IO) {
            var lastRecordedChatId = Long.MIN_VALUE
            session.chat.collect { entries ->
                if (!chatLogsEnabled.value) {
                    entries.latestLiveChatId()?.let {
                        lastRecordedChatId = maxOf(lastRecordedChatId, it)
                    }
                    return@collect
                }
                var account: String? = null
                var legacyAccount: String? = null
                lastRecordedChatId = entries.forEachNewLiveChatEntry(lastRecordedChatId) { e ->
                    if (e.kind == ChatKind.SYSTEM) return@forEachNewLiveChatEntry
                    val resolvedAccount = account ?: activeAccountKey().also { account = it }
                    val resolvedLegacyAccount = legacyAccount ?: legacyActiveAccountKey().also { legacyAccount = it }
                    val (chKey, chLabel) = when (e.kind) {
                        ChatKind.IM -> {
                            val sid = e.sessionId?.toString() ?: e.fromId?.toString() ?: "im"
                            val partner = if (!e.outgoing) {
                                e.fromName.ifBlank { "IM" }
                            } else {
                                e.peerName?.takeIf { it.isNotBlank() }
                                    ?: e.fromId?.let { session.knownName(it) }
                                    ?: "IM"
                            }
                            val imChannelKey = "im_$sid"
                            val selfId = session.selfId
                            val peerId = when {
                                e.fromId != null && e.fromId != selfId -> e.fromId

                                e.sessionId != null && selfId != null -> UUID(
                                    e.sessionId!!.mostSignificantBits xor selfId.mostSignificantBits,
                                    e.sessionId!!.leastSignificantBits xor selfId.leastSignificantBits,
                                )

                                else -> null
                            }
                            if (peerId != null) {
                                val _ = offlineOutboxStore.recordImPeer(resolvedAccount, imChannelKey, peerId, partner)
                            }
                            imChannelKey to "IM · $partner"
                        }

                        ChatKind.OBJECT_IM -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

                        ChatKind.LOCAL -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

                        ChatKind.SYSTEM -> return@forEachNewLiveChatEntry
                    }
                    chatLogStore.append(
                        resolvedAccount,
                        ChatLogRecord(
                            timestampMs = e.timestampMs,
                            channelKey = chKey,
                            channelLabel = chLabel,
                            senderName = e.fromName.ifBlank { "Resident" },
                            message = e.text,
                            outgoing = e.outgoing,
                        ),
                        legacyAccountKey = resolvedLegacyAccount,
                    )
                }
            }
        }
        // Persist group chat transcripts into the same per-account app-private log store.
        lindenLedger.bindAccount(activeAccountKey())
        performanceDeckController.bindAccount(activeAccountKey())
        hopItineraryController.bindAccount(activeAccountKey())
        scope.launch {
            session.teleportSession.collect { tpState ->
                hopItineraryController.onTeleportSessionStateChanged(tpState)
            }
        }
        landWatchdog.bindAccount(activeAccountKey(), gridScope = activeGridCacheKey.value)
        landWatchdog.attachToSession(session)
        hydrateRecentPeopleForAccount(activeAccountKey())
        scope.launch {
            session.recentPeople.drop(1).collect { entries ->
                persistRecentPeopleIfChanged(activeAccountKey(), entries)
            }
        }
        scope.launch {
            session.paymentNotices.drop(1).collect { notices ->
                val account = activeAccountKey()
                lindenLedger.onSessionNoticesChanged(account, notices)
                performanceDeckController.onSessionPaymentNoticesChanged(account, notices)
            }
        }
        scope.launch(Dispatchers.IO) {
            val lastRecordedGroupIds = HashMap<UUID, Long>()
            session.groupChat.collect { byGroup ->
                if (!chatLogsEnabled.value) {
                    for ((gid, list) in byGroup) {
                        list.latestLiveGroupChatId()?.let { maxId ->
                            val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
                            lastRecordedGroupIds[gid] = maxOf(prev, maxId)
                        }
                    }
                    return@collect
                }
                var account: String? = null
                var legacyAccount: String? = null
                for ((gid, list) in byGroup) {
                    val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
                    var groupName: String? = null
                    val updatedId = list.forEachNewLiveGroupChatEntry(prev) { g ->
                        val resolvedAccount = account ?: activeAccountKey().also { account = it }
                        val resolvedLegacyAccount = legacyAccount ?: legacyActiveAccountKey().also { legacyAccount = it }
                        val resolvedGroupName = groupName ?: (
                            session.groups.value.firstOrNull { it.id == gid }?.name ?: "Group"
                            ).also { groupName = it }
                        chatLogStore.append(
                            resolvedAccount,
                            ChatLogRecord(
                                timestampMs = g.timestampMs,
                                channelKey = "group_$gid",
                                channelLabel = "Group · $resolvedGroupName",
                                senderName = g.fromName.ifBlank { "Resident" },
                                message = g.text,
                                outgoing = g.outgoing,
                            ),
                            legacyAccountKey = resolvedLegacyAccount,
                        )
                    }
                    if (updatedId != Long.MIN_VALUE) {
                        lastRecordedGroupIds[gid] = updatedId
                    }
                }
            }
        }
        scope.launch {
            // Breadcrumb only actual region changes: the region flow re-emits
            // on handshake/movement updates for the same region (issue #50).
            session.region
                .map { r -> r?.let { it.handle to it.name } }
                .distinctUntilChanged()
                .collect { r ->
                    r?.second?.takeIf { it.isNotBlank() }?.let { name ->
                        lastKnownRegionName = name
                        bugReporter.recordBreadcrumb("region", "Entered region $name")
                        if (session.state.value == ConnectionState.CONNECTED || session.state.value == ConnectionState.RECONNECTING) {
                            syncForegroundService()
                        }
                        if (session.state.value == ConnectionState.CONNECTED) {
                            val _ = flushOutboundChatQueueOnConnect()
                        }
                    }
                }
        }
        scope.launch {
            session.teleportHistory.collect { hist ->
                if (hist.recentLocations.isEmpty()) return@collect
                val sessionGridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey }.trim()
                if (sessionGridKey.isEmpty()) return@collect
                val merged = TeleportHistoryFilter.mergeRecent(
                    incoming = hist.recentLocations,
                    existing = prefs.loadRecentTeleportLocations(sessionGridKey),
                )
                prefs.saveRecentTeleportLocations(sessionGridKey, merged)
                if (prefs.canonicalGridCacheKey(sessionGridKey) == prefs.canonicalGridCacheKey(resolveActiveGrid().key)) {
                    recentTeleportLocations.value = merged
                }
                val residentName = activeSessionResidentName.trim()
                    .ifEmpty { session.selfName?.trim().orEmpty() }
                    .ifEmpty { prefs.rememberedName.trim() }
                if (residentName.isNotEmpty()) {
                    scheduleAppSearchLandmarksSync(
                        accountScope = prefs.canonicalAccountScope(sessionGridKey, residentName),
                        gridKey = sessionGridKey,
                        residentName = residentName,
                    )
                }
            }
        }
        scope.launch {
            session.resolvedFavoriteLandmarks.collect { snapshot ->
                if (!snapshot.loaded) return@collect
                val gridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey }
                val residentName = activeSessionResidentName.trim()
                    .ifEmpty { session.selfName?.trim().orEmpty() }
                    .ifEmpty { prefs.rememberedName.trim() }
                if (gridKey.isEmpty() || residentName.isEmpty()) return@collect
                val cached = snapshot.items.map { lm ->
                    CachedFavoriteLandmark(
                        name = lm.name,
                        regionName = lm.regionName,
                        x = lm.x,
                        y = lm.y,
                        z = lm.z,
                    )
                }
                prefs.saveCachedFavoriteLandmarks(gridKey, residentName, cached)
                cachedFavoritesRevision.value += 1L
                scheduleAppSearchLandmarksSync(
                    accountScope = prefs.canonicalAccountScope(gridKey, residentName),
                    gridKey = gridKey,
                    residentName = residentName,
                )
            }
        }
        scope.launch {
            session.inventory
                .map { inv ->
                    val myOutfitsId = session.myOutfitsFolderId() ?: return@map null
                    if (myOutfitsId !in inv.loaded) return@map null
                    inv.children(myOutfitsId).map { folder ->
                        val itemCount = if (folder.id in inv.loaded) {
                            inv.items[folder.id]
                                .orEmpty()
                                .count { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
                        } else {
                            null
                        }
                        CachedOutfitMetadata(
                            folderId = folder.id,
                            name = folder.name,
                            itemCount = itemCount,
                        )
                    }
                }
                .distinctUntilChanged()
                .collect { entries ->
                    if (entries == null) return@collect
                    val accountScope = resolveActiveAccountScopeOrNull() ?: return@collect
                    syncOutfitMetadataAsync(entries, accountScope)?.join()
                }
        }
        scope.launch {
            session.inventory
                .collectLatest { inv ->
                    if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
                    if (inv.folders.isEmpty() && inv.items.isEmpty()) return@collectLatest
                    delay(1_500L)
                    val accountScope = resolveActiveAccountScopeOrNull() ?: return@collectLatest
                    val _ = persistInventorySnapshotAsync(inv, accountScope)
                }
        }
        scope.launch {
            session.state.collectLatest { st ->
                if (st == ConnectionState.CONNECTED) {
                    val accountScope = resolveActiveAccountScopeOrNull()
                    if (accountScope != null) {
                        loadGroupNoticeDigestForAccount(accountScope)
                    } else {
                        clearInMemoryGroupNoticeDigest()
                    }
                } else {
                    clearInMemoryGroupNoticeDigest()
                }
            }
        }
        scope.launch {
            combine(
                session.groupNotices,
                session.groupNoticeSummaries,
                session.groupNoticeDigestRefresh,
            ) { live, summaries, refresh ->
                Triple(live, summaries, refresh)
            }.collectLatest { (live, summaries, refresh) ->
                if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
                if (live.isEmpty() && summaries.isEmpty()) return@collectLatest
                val accountScope = resolveActiveAccountScopeOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@collectLatest
                val writeEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(accountScope)
                // Sync any ACCEPTED / DECLINED states from live notices into in-memory markers.
                val liveClaimed = live.mapNotNull { n ->
                    if (n.attachmentState != NoticeAttachmentState.AVAILABLE) n.id to n.attachmentState else null
                }
                if (liveClaimed.isNotEmpty()) {
                    _digestAttachmentStates.update { cur ->
                        val next = LinkedHashMap(cur)
                        for ((id, state) in liveClaimed) {
                            next[id] = state
                        }
                        next
                    }
                }
                delay(500L)
                if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
                if (resolveActiveAccountScopeOrNull()?.trim() != accountScope) return@collectLatest
                if (groupNoticeDigestCacheStore.currentWriteEpoch(accountScope) != writeEpoch) return@collectLatest
                val _ = persistGroupNoticeDigestAsync(
                    accountScope = accountScope,
                    lastRefreshedAtMs = refresh.lastRefreshedAtMs,
                    expectedEpoch = writeEpoch,
                )
            }
        }
        scope.launch {
            combine(
                session.state,
                session.inventory,
                session.scene.appearanceRevision,
                session.scene.structuralRevision,
            ) { st, inv, appRev, structRev ->
                if (st != ConnectionState.CONNECTED) return@combine null
                val cofId = session.currentOutfitFolderId() ?: return@combine null
                val myOutfitsId = session.myOutfitsFolderId() ?: return@combine null
                val outfitFolderIds = inv.children(myOutfitsId).mapTo(HashSet()) { it.id }
                val baseOutfitId = inv.items[cofId]
                    .orEmpty()
                    .firstOrNull { item ->
                        item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER &&
                            item.assetId in outfitFolderIds
                    }
                    ?.assetId
                    ?: return@combine null
                Triple(baseOutfitId, appRev, structRev)
            }
                .distinctUntilChanged()
                .collectLatest { trigger ->
                    val folderId = trigger?.first ?: return@collectLatest
                    val (accountScope, canonicalGridKey) = resolveActiveLookbookScopeOrNull() ?: return@collectLatest
                    val job = scheduleOutfitAppearanceSnapshotCapture(
                        folderId = folderId,
                        accountScope = accountScope,
                        canonicalGridKey = canonicalGridKey,
                        delayMs = 750L,
                    )
                    try {
                        job.join()
                    } finally {
                        if (job.isActive) {
                            job.cancel()
                        }
                    }
                }
        }
        scope.launch {
            session.scriptTeleportRequests.collect { request ->
                handleScriptTeleportRequest(request)
            }
        }
        scope.launch {
            session.notices.collect { notice ->
                when (notice) {
                    is ViewerNotice.Error -> {
                        if (isTransientSessionRecoveryNotice(notice, session.state.value)) {
                            bugReporter.recordBreadcrumb("session", "Suppressed transient recovery notice: ${notice.text}")
                        } else if (!shouldReportSessionErrorNotice(session.state.value, notice)) {
                            playUiSound(UiSoundEffect.ALERT)
                            bugReporter.recordBreadcrumb(
                                "session",
                                "Expected session rejection (${notice.reasonCode ?: notice.typedReason::class.simpleName ?: "notice"}): ${notice.text}",
                            )
                        } else {
                            playUiSound(UiSoundEffect.ALERT)
                            bugReporter.captureEvent(
                                severity = BugReportSeverity.NON_FATAL_ERROR,
                                title = "Session error: ${notice.text.take(80)}",
                                message = notice.text,
                            )
                        }
                    }

                    is ViewerNotice.Disconnected -> {
                        bugReporter.recordBreadcrumb("session", "Disconnected: ${notice.reason}")
                        if (notice.kicked) {
                            lastDisconnectWasKick = true
                            userWantsConnected = false
                            autoReconnectController.cancel()
                            loginJob?.cancel()
                            loginJob = null
                            loginUi.value = LoginUi.Idle
                            refreshActiveGrid()
                            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                            if (session.state.value == ConnectionState.CONNECTING || session.state.value == ConnectionState.LOGGING_OUT) {
                                scope.launch {
                                    session.cancelConnection()
                                    stopViewerService()
                                }
                            } else {
                                stopViewerService()
                            }
                            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                                clearSessionNotifications()
                            }
                            session.clearReconnectSnapshot()
                            session.clearVoiceContinuity()
                            chatTranslationController.resetSessionState()
                            voiceLiveCaptions.resetForDisconnect()
                            parcelAudio.resetMeteredAudioOverride()
                            parcelAudio.clearReconnectMediaContinuity()
                            parcelAudio.clearAccountScope()
                            clearUntilRelogGroupSnoozes()
                        }
                        if (!userInitiatedLogout) {
                            lastDisconnectNotice.value = DisconnectNotice(
                                reason = notice.reason,
                                regionName = session.region.value?.name ?: lastKnownRegionName,
                                kicked = notice.kicked,
                                typedReason = notice.typedReason,
                            )
                        }
                    }

                    is ViewerNotice.Teleport -> {
                        playUiSound(UiSoundEffect.TELEPORT, respectDoNotDisturb = false)
                        bugReporter.recordBreadcrumb("teleport", "Teleport notice: ${notice.text}")
                    }

                    is ViewerNotice.Info -> {
                        bugReporter.recordBreadcrumb("notice", notice.text)
                    }
                }
            }
        }
        scope.launch {
            errorRecoveryManager.activeError.collect { err ->
                if (err != null) {
                    val isExpectedHandoverRecovery =
                        !networkMonitor.isOnline.value ||
                            err.code == "CIRCUIT_TIMEOUT" ||
                            err.code == "TRANSPORT_REBIND"
                    if (isExpectedHandoverRecovery) {
                        bugReporter.recordBreadcrumb(
                            err.category,
                            "Transient recovery notice [${err.code}]: ${err.debugMessage} (attempts=${err.attempts})",
                        )
                    } else {
                        bugReporter.captureEvent(
                            severity = BugReportSeverity.NETWORK_ERROR,
                            // Title is code+category only (matching ErrorRecoveryComponents): the
                            // message suffix split one failure into two fingerprints/reports
                            // ("[CAPS_FETCH] caps" vs "[CAPS_FETCH] caps: Operation failed…").
                            title = "[${err.code}] ${err.category}",
                            message = err.debugMessage,
                            details = "attempts=${err.attempts}; details=${err.details ?: emptyMap<String, String>()}",
                        )
                    }
                }
            }
        }
        // Keep ViewerService foreground notification status synchronized with auto-reconnect state.
        scope.launch {
            autoReconnectState.collect { st ->
                val reconnectActive = isAutoReconnectStateActive(st)
                parcelAudioAutoReconnectActive.value = reconnectActive
                syncPowerWifiLock(autoReconnectActive = reconnectActive)
                when (st) {
                    is AutoReconnectState.WaitingForNetwork -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                    is AutoReconnectState.Scheduled -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                    is AutoReconnectState.Attempting -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                    is AutoReconnectState.Exhausted -> {
                        refreshActiveGrid()
                        if (session.state.value == ConnectionState.DISCONNECTED) {
                            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                            if (drainedIds.isNotEmpty()) {
                                backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                                    clearSessionNotifications()
                                }
                            }
                            stopSessionForegroundService()
                            voiceLiveCaptions.resetForDisconnect()
                            syncActiveGridSelection()
                        }
                    }

                    AutoReconnectState.Idle -> refreshActiveGrid()
                }
            }
        }
        // Prune expired outboundChatQueue entries on a schedule so expired inline replies alert
        // the user immediately without waiting for reconnect.
        scope.launch {
            outboundChatQueue.pendingMessages.collectLatest { pending ->
                val oldestPending = pending
                    .filter { it.status == QueuedChatStatus.PENDING }
                    .minByOrNull { it.enqueuedAtMs }
                    ?: return@collectLatest
                val delayMs = (outboundChatQueue.ttlMs - (System.currentTimeMillis() - oldestPending.enqueuedAtMs) + 1L)
                    .coerceAtLeast(1L)
                delay(delayMs)
                val _ = pruneExpiredOutboundChat()
            }
        }
        // Keep ViewerService Live Updates teleport progress chip synchronized with cross-region teleports.
        scope.launch {
            session.teleportSession.collect { tp ->
                if (ViewerService.isRunning) {
                    withContext(Dispatchers.Main) {
                        val _ = ViewerService.syncTeleportState(app, tp)
                    }
                }
            }
        }
        // Keep ViewerService Live Updates region restart countdown synchronized with simulator alerts.
        scope.launch {
            session.regionRestartState.collect { restartState ->
                if (ViewerService.isRunning) {
                    withContext(Dispatchers.Main) {
                        val _ = ViewerService.syncRegionRestartState(app, restartState)
                    }
                }
            }
        }
        // Keep ViewerService Live Updates background task progress synchronized with box unpacks and asset uploads.
        scope.launch {
            kotlinx.coroutines.flow.combine(
                boxUnpackCoordinator.unpackProgress,
                _activeAssetUpload,
            ) { unpack, upload ->
                BackgroundTaskLiveUpdateState.fromUnpackState(unpack) ?: upload
            }.collect { taskState ->
                if (ViewerService.isRunning) {
                    withContext(Dispatchers.Main) {
                        val _ = ViewerService.syncBackgroundTaskProgress(app, taskState)
                    }
                }
            }
        }
        teleportRallyController.startObservers()
        // Synchronize incoming/outgoing calls, spatial voice sessions, and region teleports with
        // Jetpack Core-Telecom while keeping incoming call notifications aligned with Telecom state.
        scope.launch {
            val voiceCoreFlow = kotlinx.coroutines.flow.combine(
                session.voice.state,
                session.voice.voiceContinuityActive,
                session.voice.isSpatialChannel,
                session.voice.activeCallLabel,
            ) { vs, continuityActive, isSpatial, callLabel ->
                TelecomVoiceCoreSnapshot(
                    voiceState = vs,
                    voiceContinuityActive = continuityActive,
                    isSpatialChannel = isSpatial,
                    activeCallLabel = callLabel,
                )
            }
            val telecomIncomingFlow = kotlinx.coroutines.flow.combine(
                session.voice.incomingCall,
                session.doNotDisturb,
                notifyIncomingVoiceCalls,
                silencedIncomingCallId,
                vipFriendIds,
            ) { incoming, dnd, notifyCalls, silencedId, vips ->
                resolveTelecomIncomingCall(
                    incoming = incoming,
                    doNotDisturb = dnd,
                    notifyIncomingVoiceCalls = notifyCalls,
                    silencedCallId = silencedId,
                    isVipCaller = isVipIncomingVoiceCall(incoming, vips),
                )
            }
            val headsetHookPttFlow = kotlinx.coroutines.flow.combine(
                session.voice.pttEnabled,
                voiceHardwarePttBinding,
            ) { pttEnabled, binding ->
                pttEnabled && binding == HardwarePttBinding.HEADSET_HOOK
            }
            kotlinx.coroutines.flow.combine(
                voiceCoreFlow,
                session.region,
                telecomIncomingFlow,
                headsetHookPttFlow,
            ) { core, region, telecomIncoming, headsetHookPtt ->
                TelecomSyncSnapshot(
                    core = core,
                    regionName = region?.name,
                    incomingCall = telecomIncoming,
                    headsetHookPttActive = headsetHookPtt,
                )
            }.collect { snap ->
                voiceTelecomCoordinator.syncVoiceSession(
                    voiceState = snap.core.voiceState,
                    voiceContinuityActive = snap.core.voiceContinuityActive,
                    isSpatialChannel = snap.core.isSpatialChannel,
                    activeCallLabel = snap.core.activeCallLabel,
                    regionName = snap.regionName,
                    incomingCall = snap.incomingCall,
                    headsetHookPttActive = snap.headsetHookPttActive,
                    privacyPolicy = currentNotificationPrivacyPolicy(),
                )
                if (snap.incomingCall == null && voiceTelecomCoordinator.hasActiveTelecomCall.value) {
                    withContext(Dispatchers.Main) {
                        VoiceCallNotifications.syncWithTelecomState(
                            context = app,
                            telecomCallActive = true,
                            incomingCallPending = false,
                        )
                    }
                }
            }
        }
        // Keep background headset-hook Media3 standby session synced with ViewerService's
        // microphone foreground service and release any held hardware PTT on voice disconnect,
        // PTT disable, or binding change even when MainActivity is backgrounded.
        scope.launch {
            kotlinx.coroutines.flow.combine(
                ViewerService.microphoneForegroundServiceActive,
                session.voice.state,
                session.voice.isSpatialChannel,
                session.voice.pttEnabled,
                voiceHardwarePttBinding,
            ) { micFgsActive, voiceState, isSpatial, pttEnabled, binding ->
                val spatialPttActive = voiceState == VoiceSessionState.CONNECTED &&
                    isSpatial &&
                    pttEnabled
                val hardwarePttActive = spatialPttActive && binding != HardwarePttBinding.OFF
                val standbyNeeded = micFgsActive &&
                    spatialPttActive &&
                    binding == HardwarePttBinding.HEADSET_HOOK
                hardwarePttActive to standbyNeeded
            }.collect { (hardwarePttActive, standbyNeeded) ->
                if (!hardwarePttActive) {
                    releaseHardwarePttHold(clearToggleDownTracking = true)
                }
                backgroundHeadsetPttStandbyActive.value = standbyNeeded
            }
        }
        // Keep ViewerService notification, foreground type, active-call controls, and master mute
        // synchronized with live WebRTC voice (state, mute, call label), parcel media, and audio settings.
        scope.launch {
            val voiceSyncFlow = kotlinx.coroutines.flow.combine(
                session.voice.state,
                session.voice.voiceContinuityActive,
                session.voice.microphoneMuted,
                session.voice.activeCallLabel,
                voiceEngine.audioRoutingState,
            ) { vs, continuityActive, muted, callLabel, routing ->
                VoiceStateSync(
                    voiceState = vs,
                    voiceContinuityActive = continuityActive,
                    microphoneMuted = muted,
                    voiceSpeakerOn = routing.isSpeakerActive,
                    activeCallLabel = callLabel,
                )
            }
            kotlinx.coroutines.flow.combine(
                voiceSyncFlow,
                parcelAudio.state,
                audioSettings,
            ) { voice, pa, audio ->
                VoiceServiceSyncSnapshot(
                    voiceState = voice.voiceState,
                    voiceContinuityActive = voice.voiceContinuityActive,
                    microphoneMuted = voice.microphoneMuted,
                    voiceSpeakerOn = voice.voiceSpeakerOn,
                    activeCallLabel = voice.activeCallLabel,
                    musicName = pa.music.name,
                    mediaActive = pa.isAnyStreamActive,
                    mediaContinuityActive = pa.mediaContinuityActive,
                    nowPlayingBanner = pa.nowPlayingBanner,
                    masterMuted = audio.masterMuted,
                )
            }.collect { snap ->
                bugReporter.recordBreadcrumb(
                    "voice",
                    "Voice=${snap.voiceState.name} Continuity=${snap.voiceContinuityActive} Muted=${snap.microphoneMuted} Speaker=${snap.voiceSpeakerOn} Music=${snap.musicName} MasterMuted=${snap.masterMuted}",
                )
                if (snap.voiceState == VoiceSessionState.CONNECTING || snap.voiceState == VoiceSessionState.CONNECTED) {
                    soundController.cancelStereoPanTest()
                    uiSounds.stop()
                    notificationTonePreview.stop()
                    inventorySoundPreview.stop()
                    spokenReadout.onVoiceOrRingtoneBecameActive()
                }
                val telecomPromotionPending = backgroundTelecomPromotionPending
                val isVoiceLive = isLiveVoiceSession(
                    voiceState = snap.voiceState,
                    voiceContinuityActive = snap.voiceContinuityActive,
                )
                val voiceEndedAfterTelecomAccept = telecomPromotionPending &&
                    backgroundTelecomPromotionAcceptCompleted &&
                    !isVoiceLive
                if (voiceEndedAfterTelecomAccept) {
                    clearBackgroundTelecomPromotion()
                }
                val effectiveSnap =
                    if (
                        telecomPromotionPending &&
                        !voiceEndedAfterTelecomAccept &&
                        !isVoiceLive
                    ) {
                        snap.copy(
                            voiceState = VoiceSessionState.CONNECTING,
                            activeCallLabel = snap.activeCallLabel ?: backgroundTelecomPromotionLabel,
                        )
                    } else {
                        snap
                    }
                val _ = syncVoiceAndMediaForegroundService(
                    snapshot = effectiveSnap,
                    foregroundEligible = appInForeground.value,
                    allowBackgroundMicrophonePromotion = telecomPromotionPending &&
                        !voiceEndedAfterTelecomAccept &&
                        !appInForeground.value,
                    startIfNotRunning = false,
                )
                if (snap.voiceState == VoiceSessionState.CONNECTED) {
                    clearBackgroundTelecomPromotion()
                }
            }
        }
        // Keep parcel audio metadata location hiding synced with Privacy Shield and RLVa @showloc.
        val _ = scope.launch {
            kotlinx.coroutines.flow.combine(
                privacyShieldState,
                rlvaEnabled,
                session.rlvaRestrictions,
            ) { shield, rlvaOn, _ ->
                shield.effectiveHideLocation(
                    rlvaHidesLocation = rlvaOn && !session.rlva.canShowLocation(),
                )
            }.collect { hideLoc ->
                parcelAudioHideLocation.value = hideLoc
            }
        }
        // Silently re-redact active background notification cards and summary when Privacy Shield activates.
        val _ = scope.launch {
            privacyShieldState
                .map { it.isActive }
                .distinctUntilChanged()
                .drop(1)
                .collect { active ->
                    if (active) {
                        backgroundNotifications.onPrivacyShieldStateChanged(true)
                    }
                }
        }
        // Silently refresh active voice, foreground service, and Telecom metadata when Privacy Shield
        // or RLVa @shownames / @showloc restrictions change.
        val _ = scope.launch {
            kotlinx.coroutines.flow.combine(
                privacyShieldState.map { it.isActive }.distinctUntilChanged(),
                rlvaEnabled,
                session.rlvaRestrictions,
            ) { shieldActive, rlvaOn, _ ->
                PrivacyShieldPolicy.resolveNotificationPrivacy(
                    privacyShieldActive = shieldActive,
                    canShowNames = !rlvaOn || session.rlva.canShowNames(),
                    canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
                )
            }.distinctUntilChanged()
                .drop(1)
                .collect { policy ->
                    withContext(notificationIoDispatcher) {
                        VoiceCallNotifications.refreshActiveNotifications(
                            context = app,
                            hideNames = policy.hideNames,
                        )
                    }
                    syncForegroundService()
                    voiceTelecomCoordinator.refreshPrivacyPolicy(policy)
                }
        }
        // Keep the lock-screen / Quick Settings MediaStyle notification synced with ParcelAudioPlayer.
        scope.launch {
            kotlinx.coroutines.flow.combine(
                parcelAudio.mediaNotificationState,
                audioSettings,
                parcelAudioLocaleRefresh,
            ) { mediaState, audio, _ ->
                mediaState to audio.masterMuted
            }.collect { (mediaState, masterMuted) ->
                withContext(Dispatchers.Main) {
                    ViewerService.syncMediaNotification(
                        context = app,
                        mediaSession = if (mediaState.active) mediaState.mediaSession else null,
                        metadata = mediaState.metadata,
                        isPlaying = mediaState.isPlaying,
                        masterMuted = masterMuted,
                    )
                }
            }
        }
        // Route incoming WebRTC voice call alerts respecting Do Not Disturb, the Incoming Voice Calls
        // toggle, foreground/background state, OS audio policy readiness/updates, and foreground
        // Silence actions.
        scope.launch {
            incomingCallAlertSnapshots(
                incomingCall = session.voice.incomingCall,
                doNotDisturb = session.doNotDisturb,
                notifyIncomingVoiceCalls = notifyIncomingVoiceCalls,
                appInForeground = appInForeground,
                silencedIncomingCallId = silencedIncomingCallId,
                audioPolicyState = systemAudioPolicyGate.policyState,
                vipFriendIds = vipFriendIds,
                systemDndActive = systemAudioPolicyGate.isDoNotDisturbActive,
            ).collect { snap ->
                val incoming = snap.incoming
                if (incoming == null || (snap.silencedCallId != null && snap.silencedCallId != incoming.callId)) {
                    if (silencedIncomingCallId.value != null) {
                        silencedIncomingCallId.value = null
                    }
                }
                val vipChannelCanBypassDnd = if (snap.appInForeground && snap.isVipCaller && snap.systemDndActive) {
                    val revision = incomingVoiceCallChannelRevision.value
                    withContext(Dispatchers.IO) {
                        VoiceCallNotifications.canVipIncomingCallChannelAlertUnderDnd(
                            context = app,
                            revision = revision,
                        )
                    }
                } else {
                    false
                }
                val mode = resolveIncomingCallAlertMode(
                    incoming = incoming,
                    doNotDisturb = snap.doNotDisturb,
                    notifyIncomingVoiceCalls = snap.notifyIncomingVoiceCalls,
                    appInForeground = snap.appInForeground,
                    silencedCallId = snap.silencedCallId,
                    audioPolicyWarm = snap.audioPolicyState.isCacheWarm,
                    isVipCaller = snap.isVipCaller,
                    systemDndActive = snap.systemDndActive,
                    vipChannelCanBypassDnd = vipChannelCanBypassDnd,
                )
                when (mode) {
                    IncomingCallAlertMode.FOREGROUND_RINGTONE -> {
                        withContext(Dispatchers.IO) {
                            VoiceCallNotifications.dismissIncomingCall(app)
                            if (incoming != null) {
                                inventorySoundPreview.stop()
                            }
                        }
                        if (incoming != null) {
                            uiSounds.stop()
                            notificationTonePreview.stop()
                            withContext(Dispatchers.Main) {
                                soundController.cancelStereoPanTest()
                                spokenReadout.onVoiceOrRingtoneBecameActive()
                                incomingCallRingtone.start(incoming.callId, bypassDnd = false)
                            }
                        }
                    }

                    IncomingCallAlertMode.FOREGROUND_VIP_DND_NOTIFICATION -> {
                        uiSounds.stop()
                        notificationTonePreview.stop()
                        withContext(Dispatchers.IO) {
                            inventorySoundPreview.stop()
                        }
                        withContext(Dispatchers.Main) {
                            incomingCallRingtone.stop()
                            soundController.cancelStereoPanTest()
                            spokenReadout.onVoiceOrRingtoneBecameActive()
                        }
                        if (incoming != null) {
                            val active = VoiceCallNotifications.activeIncomingCall
                            if (active?.call?.callId != incoming.callId || !active.isVipCaller) {
                                val revision = incomingVoiceCallChannelRevision.value
                                val toneUri = incomingVoiceCallRingtoneUri.value
                                val hideNames = currentNotificationPrivacyPolicy().hideNames
                                val posted = withContext(Dispatchers.IO) {
                                    VoiceCallNotifications.showIncomingCall(
                                        context = app,
                                        call = incoming,
                                        channelRevision = revision,
                                        toneUri = toneUri,
                                        isVipCaller = true,
                                        hideNames = hideNames,
                                    )
                                }
                                if (!posted) {
                                    bugReporter.recordBreadcrumb(
                                        "voice",
                                        "Failed to post foreground VIP incoming call notification for callId=${incoming.callId}",
                                    )
                                    val _ = runCatching {
                                        android.util.Log.w(
                                            "ViewerHost",
                                            "Failed to post foreground VIP incoming call notification for callId=${incoming.callId}",
                                        )
                                    }
                                }
                            }
                        }
                    }

                    IncomingCallAlertMode.PENDING_POLICY_WARMUP -> {
                        withContext(Dispatchers.Main) {
                            incomingCallRingtone.stop()
                        }
                    }

                    IncomingCallAlertMode.BACKGROUND_NOTIFICATION -> {
                        withContext(Dispatchers.Main) {
                            incomingCallRingtone.stop()
                        }
                        if (incoming != null) {
                            val revision = incomingVoiceCallChannelRevision.value
                            val toneUri = incomingVoiceCallRingtoneUri.value
                            val hideNames = currentNotificationPrivacyPolicy().hideNames
                            val posted = withContext(Dispatchers.IO) {
                                VoiceCallNotifications.showIncomingCall(
                                    context = app,
                                    call = incoming,
                                    channelRevision = revision,
                                    toneUri = toneUri,
                                    isVipCaller = snap.isVipCaller,
                                    hideNames = hideNames,
                                )
                            }
                            if (!posted) {
                                bugReporter.recordBreadcrumb(
                                    "voice",
                                    "Failed to post incoming call notification for callId=${incoming.callId}",
                                )
                                val _ = runCatching {
                                    android.util.Log.w(
                                        "ViewerHost",
                                        "Failed to post incoming call notification for callId=${incoming.callId}",
                                    )
                                }
                            }
                        }
                    }

                    IncomingCallAlertMode.NONE -> {
                        withContext(Dispatchers.Main) {
                            incomingCallRingtone.stop()
                        }
                        withContext(Dispatchers.IO) {
                            VoiceCallNotifications.dismissIncomingCall(app)
                        }
                    }
                }
            }
        }
        // Collect voice lifecycle events even when VoiceUi is closed so timed-out incoming calls
        // are always persisted in Notification Center and surface a missed-call notification.
        scope.launch {
            session.voice.events.collect { event ->
                if (event is app.linkpoint.core.voice.VoiceEvent.IncomingCallTimedOut) {
                    handleIncomingVoiceCallTimedOut(event.call)
                }
            }
        }
        // Push throttled SessionPresenceSnapshot updates from ViewerService to the Glance widget
        // and Quick Settings tiles whenever region, online friends, unread IMs, voice, or away state changes.
        scope.launch {
            val corePresenceFlow = kotlinx.coroutines.flow.combine(
                session.state,
                session.region,
                session.friends,
                session.chatUnreadState,
            ) { state, region, friends, unread ->
                PresenceCoreState(
                    connectionState = state,
                    regionName = region?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
                    onlineFriendsCount = friends.count { it.online == true },
                    unreadImCount = unread.messagesTotal,
                )
            }
            val controlsFlow = kotlinx.coroutines.flow.combine(
                session.voice.state,
                session.voice.voiceContinuityActive,
                session.voice.microphoneMuted,
                session.presenceConfig,
            ) { voiceState, voiceContinuityActive, micMuted, presenceCfg ->
                PresenceControlsState(
                    voiceActive = voiceState == VoiceSessionState.CONNECTED ||
                        voiceState == VoiceSessionState.CONNECTING ||
                        voiceContinuityActive,
                    voiceMuted = micMuted,
                    presenceStatus = presenceCfg.status,
                )
            }
            val privacyPolicyFlow = kotlinx.coroutines.flow.combine(
                privacyShieldState.map { it.isActive }.distinctUntilChanged(),
                rlvaEnabled,
                session.rlvaRestrictions,
            ) { shieldActive, rlvaOn, _ ->
                PrivacyShieldPolicy.resolveNotificationPrivacy(
                    privacyShieldActive = shieldActive,
                    canShowNames = !rlvaOn || session.rlva.canShowNames(),
                    canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
                )
            }.distinctUntilChanged()
            kotlinx.coroutines.flow.combine(corePresenceFlow, controlsFlow, privacyPolicyFlow) { core, controls, privacyPolicy ->
                Triple(core, controls, privacyPolicy)
            }.collect { (core, controls, privacyPolicy) ->
                val _ = ViewerService.publishPresenceSnapshot(
                    context = app,
                    connectionState = core.connectionState,
                    regionName = core.regionName,
                    onlineFriendsCount = core.onlineFriendsCount,
                    unreadImCount = core.unreadImCount,
                    voiceActive = controls.voiceActive,
                    voiceMuted = controls.voiceMuted,
                    presenceStatus = controls.presenceStatus,
                    privacyPolicy = privacyPolicy,
                )
            }
        }
        val wearPrivacyPolicyFlow = kotlinx.coroutines.flow.combine(
            privacyShieldState.map { it.isActive }.distinctUntilChanged(),
            rlvaEnabled,
            session.rlvaRestrictions,
        ) { shieldActive, rlvaOn, _ ->
            WearCompanionPrivacyPolicy.resolve(
                privacyShieldActive = shieldActive,
                canShowNames = !rlvaOn || session.rlva.canShowNames(),
                canShowLocation = !rlvaOn || session.rlva.canShowLocation(),
            )
        }.distinctUntilChanged()
        scope.launch {
            var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
            kotlinx.coroutines.flow.combine(
                session.state,
                session.chat,
                session.unreadImCounts,
                wearPrivacyPolicyFlow,
            ) { state, chat, unreadCounts, privacyPolicy ->
                val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                lastPrivacyPolicy = privacyPolicy
                val snapshot = WearCompanionSnapshotMapper.mapUnreadIms(
                    connectionState = state,
                    chatEntries = chat,
                    unreadImCounts = unreadCounts,
                    knownNameLookup = { id -> session.knownName(id) },
                    privacyPolicy = privacyPolicy,
                )
                snapshot to privacyChanged
            }.collect { (snapshot, forceImmediate) ->
                val _ = WearCompanionPublisher.publishUnreadIms(
                    context = app,
                    snapshot = snapshot,
                    forceImmediate = forceImmediate,
                )
            }
        }
        scope.launch {
            var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
            kotlinx.coroutines.flow.combine(
                session.state,
                session.nearby,
                wearPrivacyPolicyFlow,
            ) { state, nearby, privacyPolicy ->
                val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                lastPrivacyPolicy = privacyPolicy
                val snapshot = WearCompanionSnapshotMapper.mapNearbyRadar(
                    connectionState = state,
                    nearby = nearby,
                    knownNameLookup = { id -> session.knownName(id) },
                    privacyPolicy = privacyPolicy,
                )
                snapshot to privacyChanged
            }.collect { (snapshot, forceImmediate) ->
                val _ = WearCompanionPublisher.publishNearbyRadar(
                    context = app,
                    snapshot = snapshot,
                    forceImmediate = forceImmediate,
                )
            }
        }
        scope.launch {
            var lastLanguageTag: String? = null
            kotlinx.coroutines.flow.combine(
                session.state,
                allRoutines,
                quickRoutineStatus,
                appLanguageTag,
            ) { state, routines, status, languageTag ->
                val localeChanged = lastLanguageTag != null && lastLanguageTag != languageTag
                lastLanguageTag = languageTag
                val localizedContext = resolveLocalizedContext(
                    languageTag = languageTag,
                    forceTarget = localeChanged,
                )
                val snapshot = WearCompanionSnapshotMapper.mapRoutines(
                    connectionState = state,
                    routines = routines,
                    status = status,
                    context = localizedContext,
                )
                snapshot to localeChanged
            }.collect { (snapshot, forceImmediate) ->
                val _ = WearCompanionPublisher.publishRoutinesState(
                    context = app,
                    snapshot = snapshot,
                    forceImmediate = forceImmediate,
                )
            }
        }
        scope.launch {
            var lastPrivacyPolicy: WearCompanionPrivacyPolicy? = null
            kotlinx.coroutines.flow.combine(
                session.state,
                session.offers,
                wearPrivacyPolicyFlow,
            ) { state, offers, privacyPolicy ->
                val privacyChanged = lastPrivacyPolicy != null && lastPrivacyPolicy != privacyPolicy
                lastPrivacyPolicy = privacyPolicy
                val snapshot = WearCompanionSnapshotMapper.mapPendingOffers(
                    connectionState = state,
                    offers = offers,
                    privacyPolicy = privacyPolicy,
                )
                snapshot to privacyChanged
            }.collect { (snapshot, forceImmediate) ->
                val _ = WearCompanionPublisher.publishPendingOffers(
                    context = app,
                    snapshot = snapshot,
                    forceImmediate = forceImmediate,
                )
            }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(
                session.state,
                session.outfitsInventorySnapshot,
            ) { state, outfits ->
                WearCompanionSnapshotMapper.mapSavedOutfits(
                    connectionState = state,
                    snapshot = outfits,
                )
            }.collect { snapshot ->
                val _ = WearCompanionPublisher.publishSavedOutfits(app, snapshot)
            }
        }
        // Keep Android dynamic launcher shortcuts (most recent saved account + top favorite landmark)
        // synchronized whenever savedAccounts, favoriteLandmarks, or appLanguageTag change.
        scope.launch {
            kotlinx.coroutines.flow.combine(
                savedAccounts,
                session.favoriteLandmarks,
                appLanguageTag,
            ) { accounts, landmarks, _ ->
                accounts to landmarks
            }.collect { (accounts, landmarks) ->
                try {
                    LauncherShortcutPublisher.publish(app, accounts, landmarks)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    val _ = bugReporter.captureException(
                        throwable = t,
                        title = "Launcher shortcut sync failed",
                    )
                }
                if (accounts.isNotEmpty() || landmarks.isNotEmpty()) {
                    scheduleAppSearchLandmarksSync()
                }
            }
        }
    }

    private data class PresenceCoreState(
        val connectionState: ConnectionState,
        val regionName: String?,
        val onlineFriendsCount: Int,
        val unreadImCount: Int,
    )

    private data class PresenceControlsState(
        val voiceActive: Boolean,
        val voiceMuted: Boolean,
        val presenceStatus: PresenceStatus,
    )

    private data class TelecomVoiceCoreSnapshot(
        val voiceState: VoiceSessionState,
        val voiceContinuityActive: Boolean,
        val isSpatialChannel: Boolean,
        val activeCallLabel: String?,
    )

    private data class TelecomSyncSnapshot(
        val core: TelecomVoiceCoreSnapshot,
        val regionName: String?,
        val incomingCall: IncomingVoiceCall?,
        val headsetHookPttActive: Boolean,
    )

    private data class VoiceStateSync(
        val voiceState: VoiceSessionState,
        val voiceContinuityActive: Boolean,
        val microphoneMuted: Boolean,
        val voiceSpeakerOn: Boolean,
        val activeCallLabel: String?,
    )

    private data class VoiceServiceSyncSnapshot(
        val voiceState: VoiceSessionState,
        val voiceContinuityActive: Boolean,
        val microphoneMuted: Boolean,
        val voiceSpeakerOn: Boolean,
        val activeCallLabel: String?,
        val musicName: String,
        val mediaActive: Boolean,
        val mediaContinuityActive: Boolean,
        val nowPlayingBanner: String?,
        val masterMuted: Boolean,
    )

    fun silenceIncomingCallRingtone() {
        val currentCallId = session.voice.incomingCall.value?.callId
        if (currentCallId != null) {
            silencedIncomingCallId.value = currentCallId
        }
        incomingCallRingtone.stop()
        dismissIncomingVoiceCallNotificationAsync(expectedCallId = currentCallId)
    }

    fun acceptIncomingVoiceCall(
        callId: String?,
        fromTelecomAnswer: Boolean = false,
    ) {
        val normalizedCallId = callId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val pending = session.voice.incomingCall.value
        if (pending == null) {
            incomingCallRingtone.stop()
            dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
            return
        }
        if (!matchesIncomingCallForAccept(normalizedCallId, pending.callId)) {
            return
        }
        incomingCallRingtone.stop()
        dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
        voiceTelecomCoordinator.onLocalCallAnswered(normalizedCallId)
        val allowForegroundPromotion = appInForeground.value
        if (fromTelecomAnswer && !allowForegroundPromotion) {
            backgroundTelecomPromotionPending = true
            backgroundTelecomPromotionAcceptCompleted = false
            backgroundTelecomPromotionLabel = pending.label
        }
        val promoteSyncJob = if (allowForegroundPromotion || fromTelecomAnswer) {
            syncVoiceAndMediaForegroundService(
                snapshot = currentVoiceServiceSyncSnapshot().copy(
                    voiceState = VoiceSessionState.CONNECTING,
                    activeCallLabel = pending.label,
                ),
                foregroundEligible = allowForegroundPromotion,
                allowBackgroundMicrophonePromotion = fromTelecomAnswer && !allowForegroundPromotion,
                startIfNotRunning = allowForegroundPromotion,
            )
        } else {
            null
        }
        scope.launch {
            promoteSyncJob?.join()
            val accepted = runCatching { session.acceptIncomingVoiceCall(normalizedCallId) }
                .getOrDefault(false)
            if (!accepted) {
                voiceTelecomCoordinator.onIncomingCallAcceptFailed(normalizedCallId)
                if (voiceTelecomCoordinator.isCallOnHold.value) {
                    val _ = voiceTelecomCoordinator.requestResumeCall()
                }
            }
            if (backgroundTelecomPromotionPending) {
                val isVoiceLive = isLiveVoiceSession(
                    voiceState = session.voice.state.value,
                    voiceContinuityActive = session.voice.voiceContinuityActive.value,
                )
                if (!accepted && !isVoiceLive) {
                    // The answered call never connected: drop the promotion hold
                    // and demote the microphone type again.
                    clearBackgroundTelecomPromotion()
                    val _ = syncVoiceAndMediaForegroundService(
                        foregroundEligible = appInForeground.value,
                        startIfNotRunning = false,
                    )
                } else {
                    backgroundTelecomPromotionAcceptCompleted = true
                }
            }
        }
    }

    fun rejectIncomingVoiceCall(callId: String? = null) {
        val normalizedCallId = callId?.trim()?.takeIf { it.isNotEmpty() }
            ?: session.voice.incomingCall.value?.callId
        clearBackgroundTelecomPromotion()
        incomingCallRingtone.stop()
        dismissIncomingVoiceCallNotificationAsync(expectedCallId = normalizedCallId)
        voiceTelecomCoordinator.onIncomingCallRejectedLocally(callId)
        session.rejectIncomingVoiceCall(callId)
    }

    fun toggleVoiceMute() {
        val current = session.voice.microphoneMuted.value
        session.voice.setMicrophoneMuted(!current)
    }

    /** Routes WebRTC voice output to [deviceType] and remembers Speaker vs Earpiece handheld preference. */
    fun selectVoiceAudioRoute(deviceType: Int): Boolean {
        val applied = voiceEngine.selectAudioRoute(deviceType)
        if (applied && (deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || deviceType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) {
            val preferSpeaker = deviceType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            prefs.voiceHandheldSpeakerDefault = preferSpeaker
            voiceEngine.setDefaultHandheldSpeaker(preferSpeaker)
        }
        return applied
    }

    /** Toggles WebRTC voice output between built-in Speakerphone and Earpiece. */
    fun toggleVoiceSpeakerphone(): Boolean {
        val applied = voiceEngine.toggleSpeakerphone()
        val activeType = voiceEngine.audioRoutingState.value.activeRoute?.deviceType
        if (applied && (activeType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || activeType == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) {
            val preferSpeaker = activeType == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
            prefs.voiceHandheldSpeakerDefault = preferSpeaker
            voiceEngine.setDefaultHandheldSpeaker(preferSpeaker)
        }
        return applied
    }

    /** Refreshes the list of available voice audio routes for the route picker UI. */
    fun refreshVoiceAudioRoutes() {
        voiceEngine.refreshAudioRoutes()
    }

    /** Re-zeros the shared Android 13+ head tracker orientation to face forward. */
    fun recenterHeadTracking() {
        headTrackingHub.recenter()
    }

    fun hangUpVoiceCall() {
        clearBackgroundTelecomPromotion()
        voiceTelecomCoordinator.onLocalHangUp()
        scope.launch {
            val _ = runCatching { session.leaveVoice() }
        }
    }

    fun openVoiceCallUi() {
        requestAppNavigation(tab = "WORLD", worldTool = "VOICE_MIXER")
    }

    fun openRegionRestartEvacuationUi() {
        requestAppNavigation(tab = "WORLD")
        openNotificationDrawer()
    }

    suspend fun handleIncomingVoiceCallTimedOut(call: app.linkpoint.core.voice.IncomingVoiceCall) {
        voiceTelecomCoordinator.onIncomingCallTimedOut(call.callId)
        val _ = session.recordMissedVoiceCall(call)
        val isVipCaller = isVipIncomingVoiceCall(call, vipFriendIds.value)
        val shouldPostMissed = shouldPostMissedVoiceCallNotification(
            doNotDisturb = session.doNotDisturb.value,
            notifyMissedVoiceCalls = notifyMissedVoiceCalls.value,
            appInForeground = appInForeground.value,
            isVipCaller = isVipCaller,
        )
        withContext(Dispatchers.IO) {
            VoiceCallNotifications.dismissIncomingCall(app)
            if (shouldPostMissed) {
                val _ = VoiceCallNotifications.showMissedCall(
                    context = app,
                    call = call,
                    isVipCaller = isVipCaller,
                    hideNames = currentNotificationPrivacyPolicy().hideNames,
                )
            }
        }
    }

    /** Dismisses any active incoming voice call notification off the main thread. */
    fun dismissIncomingVoiceCallNotificationAsync(expectedCallId: String? = null) {
        val _ = scope.launch(notificationIoDispatcher) {
            VoiceCallNotifications.dismissIncomingCall(
                context = app,
                expectedCallId = expectedCallId,
            )
        }
    }

    /** Initiates a return P2P or group voice call from a missed-call card or notification. */
    fun callBackMissedVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID? = null,
        notificationId: String? = null,
    ) {
        notificationId?.let { session.markNotificationRead(it) }
        val _ = scope.launch(notificationIoDispatcher) {
            VoiceCallNotifications.dismissMissedCall(app, sessionId.toString())
        }
        openVoiceCallUi()
        scope.launch {
            val _ = runCatching {
                session.startVoiceCall(
                    sessionId = sessionId,
                    label = label,
                    isGroupCall = isGroupCall,
                    targetAgentId = targetAgentId,
                )
            }
        }
    }

    fun setVoicePttEnabled(enabled: Boolean) {
        prefs.voicePttEnabled = enabled
        session.voice.setPttEnabled(enabled)
    }

    fun setVoicePttToggleMode(toggle: Boolean) {
        prefs.voicePttToggleMode = toggle
        session.voice.setPttToggleMode(toggle)
    }

    fun isSpatialHeadsetHookPttActive(): Boolean = session.voice.isSpatialChannel.value &&
        session.voice.pttEnabled.value &&
        voiceHardwarePttBinding.value == HardwarePttBinding.HEADSET_HOOK

    fun releaseHardwarePttHold(clearToggleDownTracking: Boolean = false) {
        val voice = session.voice
        val isHoldModeActive = voice.pttEnabled.value &&
            !voice.pttToggleMode.value &&
            voice.pttActive.value
        val _ = hardwarePttKeyRouter.releaseHold(
            isHoldModePttActive = isHoldModeActive,
            clearToggleDownTracking = clearToggleDownTracking,
            onSetUserPttState = voice::setUserPttState,
        )
    }

    fun dispatchBackgroundHeadsetPttMediaButton(mediaButtonIntent: Intent?): Boolean = dispatchHardwarePttMediaButtonEvent(
        mediaButtonIntent = mediaButtonIntent,
        router = hardwarePttKeyRouter,
        binding = voiceHardwarePttBinding.value,
        voice = session.voice,
        context = app,
        hapticsEnabled = hapticFeedbackEnabled.value,
        performUiAudio = ::playUiInteractionSound,
    )

    fun setVoiceHardwarePttBinding(binding: HardwarePttBinding) {
        if (voiceHardwarePttBinding.value != binding) {
            releaseHardwarePttHold(clearToggleDownTracking = true)
        }
        prefs.voiceHardwarePttBinding = binding
        voiceHardwarePttBinding.value = binding
    }

    fun login(
        grid: Grid,
        name: String,
        password: String,
        remember: Boolean,
        start: String,
        mfaToken: String,
        savePassword: Boolean = prefs.savePasswordEnabled,
        tosAccepted: Boolean = prefs.tosAccepted(grid.key),
        isAutoReconnect: Boolean = false,
        passwordEditedManually: Boolean = false,
    ) {
        if (loginUi.value is LoginUi.Working || session.state.value != ConnectionState.DISCONNECTED) return
        val isLocalGrid = grid.key == Grid.LOCAL.key
        val targetScope = prefs.canonicalAccountScope(grid.key, name)
        if (companionSessionManager.isMonitoring(targetScope)) {
            val _ = scope.launch { companionSessionManager.disconnectCompanion(targetScope) }
        }
        // TPV compliance: never assert agree_to_tos on the user's behalf for external grids.
        // The login screen presents the grid's Terms of Service and collects explicit acceptance first.
        // The built-in On-device Local Region is hosted locally on this device and has no external ToS.
        if (!isLocalGrid && !tosAccepted) {
            loginUi.value = LoginUi.Failed(
                message = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_TOS_REQUIRED), grid.label),
                code = "terms",
                typedReason = LoginFailureReason.TermsOfServiceNotAccepted(grid.label),
            )
            return
        }
        val previousGridKey = retainedGrid?.key ?: activeSessionGridKey
        val previousResident = retainedName.takeIf { it.isNotBlank() } ?: activeSessionResidentName
        if (shouldClearSessionStateOnLogin(
                isAutoReconnect = isAutoReconnect,
                previousGridKey = previousGridKey,
                targetGridKey = grid.key,
                previousResidentName = previousResident,
                targetResidentName = name,
            )
        ) {
            autoReconnectController.cancel()
            outboundChatQueue.clear()
            clearSessionNotifications()
            parcelAudio.resetMeteredAudioOverride()
            clearUntilRelogGroupSnoozes()
        }
        userWantsConnected = true
        lastDisconnectWasKick = false
        autoReconnectController.resetIfExhausted()
        retainedGrid = grid
        retainedName = name
        retainedSecret = if (isLocalGrid) "" else password
        retainedRemember = remember
        activeEndpointPolicy.set(endpointPolicyForGrid(grid))
        streamingCache.updateImageHostPolicy(
            CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = session.mapServerUrl.value,
                endpointPolicy = activeEndpointPolicy.get(),
            ),
        )
        loginUi.value = LoginUi.Working
        refreshActiveGrid()
        syncPowerWifiLock(loginInProgress = true)
        lastDisconnectNotice.value = null
        userInitiatedLogout = false
        val serviceRunning = ViewerService.isRunning && !ViewerService.stopPending
        if (shouldSyncForegroundServiceAtLoginStart(
                appInForeground = appInForeground.value,
                serviceRunning = serviceRunning,
            )
        ) {
            syncForegroundService()
        }
        loginJob?.cancel()
        loginJob = scope.launch {
            val cleanToken = LoginClient.sanitizeMfaToken(mfaToken)
            val heldBackgroundWakeLock =
                !appInForeground.value && powerAndWifiLocks.acquireHandshakeWakeLock("login_handshake")
            connectivityObserver?.start()
            try {
                var effectiveGrid = grid
                var effectivePassword = password
                if (isLocalGrid) {
                    val readyStatus = ensureLocalGridReady(
                        canStartInForeground = shouldStartLocalGridForegroundService(
                            appInForeground = appInForeground.value,
                            serviceRunning = LocalGridService.activeInstance != null,
                        ),
                        backgroundStartMessage =
                        localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_BACKGROUND_START)),
                        startTimeoutMessage = { seconds ->
                            localRegionStartQuantityMessage(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.LOGIN_LOCAL_REGION_START_TIMEOUT),
                                seconds.toInt(),
                                seconds,
                            )
                        },
                        startLocalGrid = { startLocalGrid(prefs.localGridShareable) },
                    )
                    if (readyStatus is LocalGridStatus.Failed) {
                        loginUi.value = LoginUi.Failed(
                            message = readyStatus.message,
                            typedReason = LoginFailureReason.LocalGridFailed(readyStatus.message),
                        )
                        if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                            stopSessionForegroundService()
                        }
                        return@launch
                    }
                    val target = resolveLocalLoginTarget(
                        grid = grid,
                        enteredPassword = password,
                        readyStatus = readyStatus,
                        activeSecret = LocalGridRuntime.activeSecret(),
                    )
                    effectiveGrid = target.grid
                    effectivePassword = target.password
                }
                val handoff = _pendingHandoffSession.value
                if (!isLocalGrid &&
                    !isAutoReconnect &&
                    handoff != null &&
                    handoff.hasLocalReleaseToken &&
                    localHandoffReleaseEnabled.value
                ) {
                    val releaseResult = localHandoffCoordinator.requestSessionRelease(
                        serviceId = handoff.localServiceId,
                        nonce = handoff.localNonce,
                    )
                    val releasedCleanly = releaseResult is LocalHandoffReleaseResult.Released
                    bugReporter.recordBreadcrumb(
                        "handoff",
                        "Local session release result: ${releaseResult::class.simpleName}",
                    )
                    _pendingHandoffSession.value = handoff.copy(
                        localServiceId = null,
                        localNonce = null,
                        guidedFallbackActive = !releasedCleanly,
                    )
                }
                val req = LoginRequest(
                    grid = effectiveGrid,
                    username = name,
                    password = effectivePassword,
                    start = start,
                    mfaToken = cleanToken,
                    // Never send a stored trusted-device hash alongside a fresh TOTP code.
                    mfaHash = if (cleanToken.isNotEmpty()) "" else prefs.mfaHash(grid.key, name),
                    deviceId = prefs.deviceId,
                    platformVersion = "Android ${Build.VERSION.RELEASE}",
                    // The real CI-stamped build version, so the grid sees the actual build.
                    viewerVersion = AppVersion.read(app).versionName,
                    tosAccepted = true,
                    criticalRead = resolveCriticalReadFlag(
                        isAutoReconnect = isAutoReconnect,
                        criticalMessageSeenGridKey = criticalMessageSeenGridKey,
                        gridKey = grid.key,
                    ),
                )
                val result = LoginClient.login(
                    capabilityHttp,
                    req,
                    endpointPolicy = activeEndpointPolicy.get(),
                )
                if (remember) {
                    result.mfaHash?.let { prefs.saveMfaHash(grid.key, name, it) }
                } else {
                    prefs.clearMfaHash(grid.key, name)
                }
                prefs.gridKey = grid.key
                refreshActiveGrid()
                prefs.remember = remember
                prefs.savePasswordEnabled = savePassword
                prefs.startLocation = start
                prefs.rememberedName = if (remember) name else ""
                if (!isLocalGrid) {
                    if (savePassword && remember) {
                        prefs.savePassword(grid.key, name, password)
                    } else {
                        prefs.clearSavedPassword(grid.key, name)
                    }
                    if (LoginCredentialPolicy.shouldOfferSave(
                            gridKey = grid.key,
                            residentName = name,
                            password = password,
                            passwordEditedManually = passwordEditedManually,
                            isAutoReconnect = isAutoReconnect,
                        )
                    ) {
                        val trimmedName = name.trim()
                        _pendingCredentialSave.value = PendingCredentialSave(
                            id = LoginCredentialCodec.formatIdentifier(trimmedName, grid.key),
                            gridKey = LoginCredentialCodec.normalizeGridKey(grid.key),
                            residentName = trimmedName,
                            password = password,
                        )
                    }
                }
                if (remember && name.trim().isNotEmpty()) {
                    savedAccounts.value = prefs.upsertSavedAccount(
                        SavedAccountProfile(
                            gridKey = grid.key,
                            gridLabel = grid.label,
                            residentName = name.trim(),
                            startLocation = start.ifBlank { "last" },
                            lastLoginMs = System.currentTimeMillis(),
                        ),
                    )
                }
                savedPasswordCount.value = prefs.savedPasswordCount()
                val priorSessionGridKey = OutboundChatQueue.normalizeGridKey(activeSessionGridKey)
                val nextSessionGridKey = OutboundChatQueue.normalizeGridKey(grid.key)
                val priorSelfId = session.selfId ?: session.retainedReconnectAgentId
                val nextSelfId = runCatching { UUID.fromString(result.agentId) }.getOrNull()
                val sessionChanged =
                    (priorSessionGridKey != null && nextSessionGridKey != null && priorSessionGridKey != nextSessionGridKey) ||
                        (priorSelfId != null && nextSelfId != null && priorSelfId != nextSelfId)
                if (sessionChanged) {
                    clearSessionTransientState(userInitiated = false)
                }
                val clearTransientForRelog = shouldClearSessionAudioAndSnoozesOnLogin(
                    isAutoReconnect = isAutoReconnect,
                    sessionChanged = sessionChanged,
                )
                if (clearTransientForRelog) {
                    parcelAudio.resetMeteredAudioOverride()
                }
                activeSessionGridKey = grid.key
                activeSessionResidentName = name.trim().ifEmpty { "${result.firstName} ${result.lastName}".trim() }
                switchActiveGridCache(
                    grid = grid,
                    clearUntilRelogGroupSnoozes = clearTransientForRelog,
                )
                session.connect(result, grid, isAutoReconnect = isAutoReconnect)
                _pendingHandoffSession.value?.let { pending ->
                    requestAppNavigation(
                        tab = pending.tab,
                        moreScreen = pending.moreScreen,
                        clearMoreScreen = pending.moreScreen == null,
                    )
                    _pendingHandoffSession.value = null
                }
                session.accountMaturity.value.current?.let { confirmed ->
                    prefs.lastSyncedMaturityRating = confirmed.code
                    lastSyncedMaturityRating.value = confirmed.code
                }
                clearLoginFormDraft()
                loginUi.value = LoginUi.Idle
            } catch (e: kotlinx.coroutines.CancellationException) {
                val replacedByNewerLogin = loginJob != null &&
                    loginJob !== kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
                if (!replacedByNewerLogin) {
                    loginUi.value = LoginUi.Idle
                }
                if (shouldStopForegroundServiceOnLoginAbort(
                        connectionState = session.state.value,
                        autoReconnectActive = isAutoReconnectActive(),
                        replacedByNewerLogin = replacedByNewerLogin,
                    )
                ) {
                    stopSessionForegroundService()
                }
                throw e
            } catch (e: LoginFailure) {
                // A critical-message refusal has now actually displayed the grid's message to
                // the user (LoginUi.Failed shows it) on an interactive login, so the next
                // interactive attempt for this grid may honestly assert read_critical.
                if (shouldRecordCriticalMessageSeen(isAutoReconnect = isAutoReconnect, failureCode = e.code)) {
                    criticalMessageSeenGridKey = grid.key
                }
                if (e.mfaRequired) {
                    // Purge any stale or expired trusted-device hash so retries submit cleanly.
                    prefs.clearMfaHash(grid.key, name)
                    stopViewerService()
                    loginUi.value = LoginUi.NeedsMfa(
                        message = e.debugMessage,
                        rejectedCode = e.code == "mfa_failed" || e.reason == "mfa_failure" || cleanToken.isNotEmpty(),
                        typedReason = e.typedReason,
                    )
                } else {
                    loginUi.value = LoginUi.Failed(
                        message = e.debugMessage,
                        code = e.code,
                        typedReason = e.typedReason,
                    )
                }
                if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                    stopSessionForegroundService()
                }
            } catch (e: LoginValidationException) {
                loginUi.value = LoginUi.Failed(
                    message = e.debugMessage,
                    typedReason = e.typedReason,
                )
                if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                    stopSessionForegroundService()
                }
            } catch (e: IllegalArgumentException) {
                loginUi.value = LoginUi.Failed(
                    message = e.message ?: loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_CHECK_DETAILS)),
                    typedReason = LoginFailureReason.InvalidInput,
                )
                if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                    stopSessionForegroundService()
                }
            } catch (e: LoginTransportException) {
                loginUi.value = LoginUi.Failed(
                    message = e.debugMessage,
                    typedReason = e.typedReason,
                )
                if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                    stopSessionForegroundService()
                }
            } catch (e: Exception) {
                val detail =
                    e.message ?: e::class.simpleName
                        ?: loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_UNKNOWN_ERROR))
                loginUi.value = LoginUi.Failed(
                    message = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_COULD_NOT_CONNECT), detail),
                    typedReason = LoginFailureReason.ConnectionError(detail),
                )
                if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                    stopSessionForegroundService()
                }
            } finally {
                if (heldBackgroundWakeLock) {
                    powerAndWifiLocks.releaseHandshakeWakeLock("login_handshake")
                }
                if (loginJob === kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]) {
                    loginJob = null
                }
                if (loginUi.value !is LoginUi.NeedsMfa) {
                    syncPowerWifiLock()
                }
                refreshActiveGrid()
            }
        }
    }

    private fun abortInFlightLindenLoginAndConnection(markUserInitiatedLogout: Boolean = false): Job? {
        userWantsConnected = false
        autoReconnectController.cancel()
        loginJob?.cancel()
        loginJob = null
        loginUi.value = LoginUi.Idle
        session.clearReconnectSnapshot()
        session.clearVoiceContinuity()
        parcelAudio.clearReconnectMediaContinuity()
        return if (session.state.value != ConnectionState.DISCONNECTED) {
            if (markUserInitiatedLogout) {
                userInitiatedLogout = true
            }
            scope.launch {
                session.cancelConnection()
                stopViewerService()
            }
        } else {
            stopViewerService()
            null
        }
    }

    /** Immediately cancels any in-flight login HTTP request, auto-reconnect loop, region handshake, or logout wait. */
    fun cancelLogin() {
        userWantsConnected = false
        autoReconnectController.cancel()
        loginJob?.cancel()
        loginJob = null
        loginUi.value = LoginUi.Idle
        refreshActiveGrid()
        outboundChatQueue.clear()
        clearSessionNotifications()
        session.clearReconnectSnapshot()
        session.clearVoiceContinuity()
        chatTranslationController.resetSessionState()
        chatIntelligenceController.resetSessionState()
        voiceLiveCaptions.resetForDisconnect()
        parcelAudio.resetMeteredAudioOverride()
        parcelAudio.clearReconnectMediaContinuity()
        parcelAudio.clearAccountScope()
        clearUntilRelogGroupSnoozes()
        if (session.state.value == ConnectionState.CONNECTING || session.state.value == ConnectionState.LOGGING_OUT) {
            userInitiatedLogout = true
            scope.launch {
                session.cancelConnection()
                stopViewerService()
                syncActiveGridSelection()
            }
        } else if (session.state.value == ConnectionState.DISCONNECTED) {
            stopViewerService()
            syncActiveGridSelection()
        }
    }

    fun clearRetainedChat() {
        session.clearRetainedChat()
    }

    fun dismissDisconnectNotice() {
        lastDisconnectNotice.value = null
        session.clearRetainedChat()
    }

    /** Manually retries pending recovery tasks and requests coordinated transport recovery if active. */
    fun retryActiveRecovery() {
        scope.launch {
            errorRecoveryManager.clearActiveError()
            errorRecoveryManager.processRetryQueue()
            if (
                networkMonitor.isOnline.value &&
                (session.state.value == ConnectionState.RECONNECTING || session.state.value == ConnectionState.CONNECTED)
            ) {
                session.requestTransportRecovery(TransportRecoveryTrigger.MANUAL)
            }
        }
    }

    /** Wakes any scheduled auto-reconnect backoff immediately and triggers active recovery. */
    fun retryAutoReconnectNow() {
        autoReconnectController.wakeScheduledBackoff()
        if (autoReconnectState.value is AutoReconnectState.Exhausted) {
            autoReconnectController.resetIfExhausted()
            if (canAutoReconnect()) {
                scheduleAutoReconnect()
            }
        }
        retryActiveRecovery()
    }

    /** Cancels any active or exhausted auto-reconnect loop and tears down its foreground service and continuity state. */
    fun cancelAutoReconnect() {
        val wasAutoReconnectActive = autoReconnectController.isActive
        val currentReconnectState = autoReconnectState.value
        val _ = executeCancelAutoReconnect(
            wasAutoReconnectActive = wasAutoReconnectActive,
            autoReconnectState = currentReconnectState,
            connectionState = session.state.value,
            clearUserWantsConnected = { userWantsConnected = false },
            cancelController = { autoReconnectController.cancel() },
            resetExhausted = { autoReconnectController.resetIfExhausted() },
            cancelReconnectLogin = {
                loginJob?.cancel()
                loginJob = null
                loginUi.value = LoginUi.Idle
            },
            refreshActiveGrid = { refreshActiveGrid() },
            drainOutboundChat = { outboundChatQueue.drainAll().map { it.clientId } },
            clearContinuityState = {
                session.clearReconnectSnapshot()
                session.clearVoiceContinuity()
                chatTranslationController.resetSessionState()
                chatIntelligenceController.resetSessionState()
                voiceLiveCaptions.resetForDisconnect()
                parcelAudio.resetMeteredAudioOverride()
                parcelAudio.clearReconnectMediaContinuity()
                clearUntilRelogGroupSnoozes()
            },
            cancelConnectionAndStopService = {
                scope.launch {
                    session.cancelConnection()
                    stopViewerService()
                    syncActiveGridSelection()
                }
            },
            stopServiceAndSyncGrid = {
                stopViewerService()
                syncActiveGridSelection()
            },
            failTrackedDirectReplies = { drainedIds ->
                backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                    clearSessionNotifications()
                }
            },
        )
    }

    fun clearLoginPrompt() {
        if (loginUi.value is LoginUi.NeedsMfa || loginUi.value is LoginUi.Failed) {
            loginUi.value = LoginUi.Idle
        }
    }

    fun savedCustomCameraSnap(): CameraSnapAngle? = CameraSnapAngle.parse(prefs.customCameraSnapRaw)

    fun saveCustomCameraSnap(angle: CameraSnapAngle) {
        prefs.customCameraSnapRaw = angle.serialize()
    }

    fun clearSavedPasswordFor(gridKey: String, name: String) {
        prefs.clearSavedPassword(gridKey, name)
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    fun clearAllSavedPasswords() {
        prefs.clearAllSavedPasswords()
        savedPasswordCount.value = prefs.savedPasswordCount()
    }

    private val cacheOverviewRefreshGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    var lastCacheOverviewRefreshJob: kotlinx.coroutines.Job? = null

    fun setCacheOverviewForTest(overview: CacheOverview) {
        cacheOverviewRefreshGeneration.incrementAndGet()
        lastCacheOverviewRefreshJob?.cancel()
        cacheOverview.value = overview
    }

    fun refreshCacheOverview() {
        val generation = cacheOverviewRefreshGeneration.incrementAndGet()
        lastCacheOverviewRefreshJob?.cancel()
        val job = scope.launch(Dispatchers.IO) {
            gridCacheMutex.withLock {
                val _ = webViewStorage.refreshStorageSnapshot()
                val _ = chatTranslationController.refreshStorageSnapshot()
                val snapshot = caches.overview()
                if (cacheOverviewRefreshGeneration.get() == generation) {
                    cacheOverview.value = snapshot
                }
            }
        }
        lastCacheOverviewRefreshJob = job
        trackGridCacheJob(job)
    }

    @Volatile
    var lastCacheLimitReconfigureJob: kotlinx.coroutines.Job? = null

    enum class StreamingCacheResetAudioMode {
        /** Releases active parcel audio players before reset and reconnects them in `finally`. */
        RELEASE_AND_RECONNECT,

        /** Permanently releases parcel audio and resets metered override before reset without reconnecting. */
        FULL_RELEASE,
    }

    /**
     * Coordinates main-thread teardown of active parcel audio and `VIDEO_OVERLAY` ExoPlayers
     * before a streaming [androidx.media3.datasource.cache.SimpleCache] reset under [gridCacheMutex],
     * then increments [streamingCacheGeneration] and (when applicable) reconnects parcel audio in `finally`.
     */
    suspend fun <T> withStreamingCacheResetLocked(
        resetStreamingCache: Boolean,
        audioMode: StreamingCacheResetAudioMode = StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT,
        afterMainTeardown: () -> Unit = {},
        block: suspend () -> T,
    ): T {
        if (!resetStreamingCache) {
            return block()
        }
        streamingCache.beginStreamingReset()
        return try {
            withContext(Dispatchers.Main) {
                when (audioMode) {
                    StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT -> parcelAudio.releaseActivePlayersForCacheReset()

                    StreamingCacheResetAudioMode.FULL_RELEASE -> {
                        parcelAudio.resetMeteredAudioOverride()
                        parcelAudio.release()
                    }
                }
                activeExoPlayerRegistry.releaseVideoOverlaysForCacheReset()
                afterMainTeardown()
            }
            try {
                block()
            } finally {
                _streamingCacheGeneration.update { it + 1L }
                if (audioMode == StreamingCacheResetAudioMode.RELEASE_AND_RECONNECT) {
                    withContext(Dispatchers.Main + NonCancellable) {
                        parcelAudio.reconnectActiveStreams()
                    }
                }
            }
        } finally {
            streamingCache.endStreamingReset()
        }
    }

    fun applyCacheTotalLimitMbAsync(limitMb: Int): kotlinx.coroutines.Job = scope.launch(Dispatchers.IO) {
        gridCacheMutex.withLock {
            caches.setTotalLimitMb(limitMb)
            val newRoot = caches.rootDirectory()
            val newStreamingLimit = caches.bucketLimitBytes(CacheBucket.STREAMING)
            val newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
            val needsStreamReset = streamingCache.willResetStreamingCache(
                newRootDir = newRoot,
                newStreamingLimitBytes = newStreamingLimit,
                newStreamingEnabled = newStreamingEnabled,
            )
            withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                streamingCache.reconfigure(
                    newRootDir = newRoot,
                    newStreamingLimitBytes = newStreamingLimit,
                    newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                    newStreamingEnabled = newStreamingEnabled,
                    newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                )
                caches.enforceGlobalBudget()
                publishCacheOverview(caches.overview())
            }
        }
    }.also {
        lastCacheLimitReconfigureJob = it
        trackGridCacheJob(it)
    }

    fun setCacheTotalLimitMb(limitMb: Int) {
        prefs.cacheTotalLimitMb = limitMb
        val applied = prefs.cacheTotalLimitMb
        cacheTotalLimitMb.value = applied
        val _ = applyCacheTotalLimitMbAsync(applied)
    }

    /** Runs [action] while holding [gridCacheMutex] to serialize cache configuration and transitions. */
    suspend fun <T> withGridCacheLock(action: suspend () -> T): T = gridCacheMutex.withLock { action() }

    /** Suspends until any in-flight serialized grid cache operation releases [gridCacheMutex]. */
    private val pendingGridCacheJobs = java.util.concurrent.CopyOnWriteArrayList<Job>()

    fun trackGridCacheJob(job: Job) {
        val _ = pendingGridCacheJobs.add(job)
        val _ = job.invokeOnCompletion { val _ = pendingGridCacheJobs.remove(job) }
    }

    suspend fun awaitGridCacheIdle() {
        while (true) {
            val jobs = pendingGridCacheJobs.toList()
            if (jobs.isEmpty()) break
            jobs.forEach { it.join() }
        }
        gridCacheMutex.withLock {}
    }

    /**
     * Switch all disk and in-memory caches to [grid]'s isolated namespace before connecting to a
     * session on that grid, preventing cross-grid asset/UUID collisions and data leakage.
     */
    suspend fun switchActiveGridCache(
        grid: Grid,
        updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD,
        clearUntilRelogGroupSnoozes: Boolean = true,
        shouldProceedLocked: () -> Boolean = { true },
    ) {
        gridCacheMutex.withLock {
            if (!shouldProceedLocked()) return
            switchActiveGridCacheLocked(
                grid = grid,
                updateLindenSession = updateLindenSession,
                clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
            )
        }
    }

    fun reloadAutomationPrefs(
        gridScope: String,
        cancelPendingTriggers: Boolean = false,
    ) {
        val canonicalScope = prefs.resolveGridScope(gridScope)
        if (cancelPendingTriggers) {
            automationRuleEngine.onGridSwitched()
        }
        val reloadedRoutines = prefs.loadCustomRoutines(canonicalScope)
        customRoutinesState.value = reloadedRoutines
        allRoutinesState.value = BuiltInRoutines.ALL + reloadedRoutines
        val reloadedRules = (prefs.loadAutomationRules(canonicalScope) ?: DefaultAutomationRules.STARTER_RULES)
            .map { rule -> if (rule.gridScope.isBlank()) rule.copy(gridScope = canonicalScope) else rule }
        automationRulesState.value = reloadedRules
    }

    private fun reloadGridScopedPrefs(
        targetKey: String,
        gridKey: String,
        clearUntilRelogGroupSnoozes: Boolean = true,
    ) {
        val reloadedOverrides = prefs.loadAvatarOverrideRecords(targetKey)
        avatarOverrideRecords.value = reloadedOverrides
        avatarOverrides.value = reloadedOverrides.mapValues { it.value.override }
        contacts.value = prefs.loadContacts(targetKey)
        chatTranslationAutoThreadIds.value = prefs.loadChatTranslationAutoThreadIds(targetKey)
        chatAiOptOutThreadIds.value = prefs.loadChatAiOptOutThreadIds(targetKey)
        reloadPersistedGroupChatSilence(targetKey, clearUntilRelog = clearUntilRelogGroupSnoozes)
        val reloadedRlvaOwners = prefs.loadRlvaTrustedOwners(targetKey)
        rlvaTrustedOwners.value = reloadedRlvaOwners
        val reloadedRlvaPolicy = prefs.loadRlvaTrustPolicy(targetKey)
        rlvaTrustPolicy.value = reloadedRlvaPolicy
        val reloadedLovenseConfig = prefs.loadLovenseConfig(targetKey)
        lovenseConfig.value = reloadedLovenseConfig
        lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(targetKey)
        recentTeleportLocations.value = prefs.loadRecentTeleportLocations(gridKey)
        syncFavoriteLandmarkOrderFromPrefs()
        syncUserProtectedFoldersFromPrefs()
        session.setRlvaTrustedOwners(reloadedRlvaOwners)
        session.setRlvaTrustPolicy(reloadedRlvaPolicy)
        session.configureLovense(reloadedLovenseConfig)
        reloadAutomationPrefs(targetKey, cancelPendingTriggers = true)
    }

    private fun resolveActiveAccountScopeOrNull(): String? {
        val gridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey.trim() }
        val residentName = activeSessionResidentName.trim()
            .ifEmpty { session.selfName?.trim().orEmpty() }
            .ifEmpty { prefs.rememberedName.trim() }
        if (gridKey.isEmpty() || residentName.isEmpty()) return null
        return prefs.canonicalAccountScope(gridKey, residentName)
    }

    private fun resolveActiveLookbookScopeOrNull(): Pair<String, String>? {
        val gridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey.trim() }
        val residentName = activeSessionResidentName.trim()
            .ifEmpty { session.selfName?.trim().orEmpty() }
            .ifEmpty { prefs.rememberedName.trim() }
        if (gridKey.isEmpty() || residentName.isEmpty()) return null
        val customGrids = prefs.loadCustomGrids()
        val accountScope = prefs.canonicalAccountScope(gridKey, residentName, customGrids)
        val canonicalGridKey = prefs.canonicalGridCacheKey(gridKey, customGrids)
        return accountScope to canonicalGridKey
    }

    private val lookbookWriteJobsLock = Any()
    private val pendingLookbookWriteJobsByAccount = HashMap<String, MutableSet<Job>>()

    fun trackLookbookWriteJob(
        accountScope: String,
        block: suspend (OutfitLookbookStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = outfitLookbookStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(lookbookWriteJobsLock) {
            val _ = pendingLookbookWriteJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(lookbookWriteJobsLock) {
                val jobs = pendingLookbookWriteJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingLookbookWriteJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    private fun cancelPendingLookbookWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            pendingLookbookWriteJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelPendingLookbookWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            val matchingScopes = pendingLookbookWriteJobsByAccount.keys.filter { scopeKey ->
                OutfitLookbookStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingLookbookWriteJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelAllPendingLookbookWrites() {
        val jobsToCancel = synchronized(lookbookWriteJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingLookbookWriteJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingLookbookWriteJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    internal fun syncOutfitMetadataAsync(
        entries: List<CachedOutfitMetadata>,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
    ): Job? {
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trackLookbookWriteJob(targetScope) { epoch ->
            val merged = outfitLookbookStore.syncOutfitMetadataPreservingTagsOrNull(
                accountScope = targetScope,
                entries = entries,
                expectedEpoch = epoch,
            ) ?: return@trackLookbookWriteJob
            if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
            if (outfitLookbookStore.currentWriteEpoch(targetScope) != epoch) return@trackLookbookWriteJob
            outfitTagsByFolder.value = merged
                .asSequence()
                .filter { it.tags.isNotEmpty() }
                .associate { it.folderId to it.tags }
            outfitColorsByFolder.value = merged
                .asSequence()
                .filter { it.dominantColors.isNotEmpty() }
                .associate { it.folderId to it.dominantColors }
            outfitWearHistoryByFolder.value = merged
                .asSequence()
                .filter { it.wearCount > 0 || (it.lastWornAtMs ?: 0L) > 0L }
                .associate {
                    it.folderId to OutfitWearHistory(
                        wearCount = it.wearCount,
                        lastWornAtMs = it.lastWornAtMs,
                    )
                }
            outfitThumbnailRevision.value += 1L
            scheduleAppSearchOutfitsSync(targetScope)
        }
    }

    fun scheduleOutfitAppearanceSnapshotCapture(
        folderId: UUID,
        accountScope: String,
        canonicalGridKey: String,
        delayMs: Long = 750L,
    ): Job {
        val targetScope = accountScope.trim()
        val targetGridKey = canonicalGridKey.trim()
        return trackLookbookWriteJob(targetScope) { epoch ->
            if (delayMs > 0L) {
                delay(delayMs)
            }
            if (!currentCoroutineContext().isActive) return@trackLookbookWriteJob
            if (session.state.value != ConnectionState.CONNECTED) return@trackLookbookWriteJob
            val currentScope = resolveActiveLookbookScopeOrNull()
            if (currentScope != null && (currentScope.first != targetScope || currentScope.second != targetGridKey)) {
                return@trackLookbookWriteJob
            }
            val _ = captureOutfitAppearanceSnapshot(
                folderId = folderId,
                accountScope = targetScope,
                canonicalGridKey = targetGridKey,
                expectedEpoch = epoch,
            )
        }
    }

    private val inventorySnapshotJobsLock = Any()
    private val pendingInventorySnapshotJobsByAccount = HashMap<String, MutableSet<Job>>()

    private fun trackInventorySnapshotWriteJob(
        accountScope: String,
        block: suspend (OfflineInventorySnapshotStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = offlineInventorySnapshotStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(inventorySnapshotJobsLock) {
            val _ = pendingInventorySnapshotJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(inventorySnapshotJobsLock) {
                val jobs = pendingInventorySnapshotJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingInventorySnapshotJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    private fun cancelPendingInventorySnapshotWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            pendingInventorySnapshotJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelPendingInventorySnapshotWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            val matchingScopes = pendingInventorySnapshotJobsByAccount.keys.filter { scopeKey ->
                OfflineInventorySnapshotStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingInventorySnapshotJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelAllPendingInventorySnapshotWrites() {
        val jobsToCancel = synchronized(inventorySnapshotJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingInventorySnapshotJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingInventorySnapshotJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    fun persistInventorySnapshotAsync(
        state: InventoryState,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
    ): Job? {
        if (state.folders.isEmpty() && state.items.isEmpty()) return null
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trackInventorySnapshotWriteJob(targetScope) { epoch ->
            val _ = offlineInventorySnapshotStore.saveSnapshot(
                accountScope = targetScope,
                state = state,
                expectedEpoch = epoch,
            )
        }
    }

    private val groupNoticeDigestJobsLock = Any()
    private val pendingGroupNoticeDigestJobsByAccount = HashMap<String, MutableSet<Job>>()

    private fun trackGroupNoticeDigestWriteJob(
        accountScope: String,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null,
        block: suspend (GroupNoticeDigestCacheStore.WriteEpoch) -> Unit,
    ): Job {
        val normalizedScope = accountScope.trim()
        val epoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            block(epoch)
        }
        synchronized(groupNoticeDigestJobsLock) {
            val _ = pendingGroupNoticeDigestJobsByAccount
                .getOrPut(normalizedScope) { LinkedHashSet() }
                .add(job)
        }
        val _ = job.invokeOnCompletion {
            synchronized(groupNoticeDigestJobsLock) {
                val jobs = pendingGroupNoticeDigestJobsByAccount[normalizedScope]
                if (jobs != null) {
                    val _ = jobs.remove(job)
                    if (jobs.isEmpty()) {
                        val _ = pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)
                    }
                }
            }
        }
        val _ = job.start()
        return job
    }

    private fun cancelPendingGroupNoticeDigestWritesForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) return
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            pendingGroupNoticeDigestJobsByAccount.remove(normalizedScope)?.toList().orEmpty()
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey: String) {
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            val matchingScopes = pendingGroupNoticeDigestJobsByAccount.keys.filter { scopeKey ->
                GroupNoticeDigestCacheStore.matchesGrid(scopeKey, safeGrid)
            }
            val collected = ArrayList<Job>()
            for (scopeKey in matchingScopes) {
                pendingGroupNoticeDigestJobsByAccount.remove(scopeKey)?.let { collected.addAll(it) }
            }
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun cancelAllPendingGroupNoticeDigestWrites() {
        val jobsToCancel = synchronized(groupNoticeDigestJobsLock) {
            val collected = ArrayList<Job>()
            for (jobs in pendingGroupNoticeDigestJobsByAccount.values) {
                collected.addAll(jobs)
            }
            pendingGroupNoticeDigestJobsByAccount.clear()
            collected
        }
        for (job in jobsToCancel) {
            job.cancel()
        }
    }

    private fun clearInMemoryGroupNoticeDigest() {
        synchronized(groupNoticeDigestMemoryLock) {
            loadedDigestAccountScope = null
            _cachedGroupNoticeDigest.value = null
            _digestReadNoticeIds.value = emptySet()
            _digestAttachmentStates.value = emptyMap()
        }
    }

    private fun clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey: String) {
        synchronized(groupNoticeDigestMemoryLock) {
            val loadedScope = loadedDigestAccountScope ?: return
            if (GroupNoticeDigestCacheStore.matchesGrid(loadedScope, gridCacheKey)) {
                clearInMemoryGroupNoticeDigest()
            }
        }
    }

    private fun clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope: String) {
        val normalizedScope = accountScope.trim()
        synchronized(groupNoticeDigestMemoryLock) {
            if (normalizedScope.isNotEmpty() && loadedDigestAccountScope == normalizedScope) {
                clearInMemoryGroupNoticeDigest()
            }
        }
    }

    fun seedLoadedGroupNoticeDigestForTest(
        accountScope: String,
        snapshot: GroupNoticeDigestSnapshot?,
        readNoticeIds: Set<UUID> = snapshot?.readNoticeUuidSet().orEmpty(),
        attachmentStates: Map<UUID, NoticeAttachmentState> = snapshot?.attachmentStateMap().orEmpty(),
    ) {
        synchronized(groupNoticeDigestMemoryLock) {
            loadedDigestAccountScope = accountScope.trim().takeIf { it.isNotEmpty() }
            _cachedGroupNoticeDigest.value = snapshot
            _digestReadNoticeIds.value = readNoticeIds
            _digestAttachmentStates.value = attachmentStates
        }
    }

    suspend fun loadGroupNoticeDigestForAccount(accountScope: String) {
        val normalizedScope = accountScope.trim()
        if (normalizedScope.isEmpty()) {
            clearInMemoryGroupNoticeDigest()
            return
        }
        synchronized(groupNoticeDigestMemoryLock) {
            if (session.state.value != ConnectionState.CONNECTED ||
                resolveActiveAccountScopeOrNull()?.trim() != normalizedScope
            ) {
                return
            }
            if (loadedDigestAccountScope != normalizedScope) {
                clearInMemoryGroupNoticeDigest()
            }
        }
        val loadEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val snapshot = withContext(Dispatchers.IO) {
            groupNoticeDigestCacheStore.loadDigest(normalizedScope)
        }
        val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, loadEpoch) {
            synchronized(groupNoticeDigestMemoryLock) {
                if (session.state.value != ConnectionState.CONNECTED ||
                    resolveActiveAccountScopeOrNull()?.trim() != normalizedScope
                ) {
                    return@synchronized
                }
                loadedDigestAccountScope = normalizedScope
                _cachedGroupNoticeDigest.value = snapshot
                if (snapshot != null) {
                    _digestReadNoticeIds.update { cur -> cur + snapshot.readNoticeUuidSet() }
                    _digestAttachmentStates.update { cur ->
                        val merged = LinkedHashMap(snapshot.attachmentStateMap())
                        merged.putAll(cur)
                        merged
                    }
                }
            }
        }
    }

    fun markDigestNoticeRead(noticeId: UUID) {
        val added = _digestReadNoticeIds.value.none { it == noticeId }
        if (added) {
            _digestReadNoticeIds.update { it + noticeId }
        }
        val accountScope = resolveActiveAccountScopeOrNull() ?: return
        val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
    }

    fun recordDigestAttachmentState(noticeId: UUID, state: NoticeAttachmentState) {
        if (state == NoticeAttachmentState.AVAILABLE) return
        _digestAttachmentStates.update { it + (noticeId to state) }
        val accountScope = resolveActiveAccountScopeOrNull() ?: return
        val _ = persistGroupNoticeDigestAsync(accountScope = accountScope)
    }

    fun persistGroupNoticeDigestAsync(
        accountScope: String? = resolveActiveAccountScopeOrNull(),
        lastRefreshedAtMs: Long? = session.groupNoticeDigestRefresh.value.lastRefreshedAtMs,
        expectedEpoch: GroupNoticeDigestCacheStore.WriteEpoch? = null,
        delayMs: Long = 0L,
    ): Job? {
        val normalizedScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val capturedEpoch = expectedEpoch ?: groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope)
        val live = session.groupNotices.value
        val summaries = session.groupNoticeSummaries.value
        val groupNames = buildMap {
            session.knownGroupNames.value.forEach { (id, name) ->
                if (name.isNotBlank() && name != "—") put(id, name)
            }
            session.groups.value.forEach { g ->
                if (g.name.isNotBlank() && g.name != "—") put(g.id, g.name)
            }
        }
        val readIds = _digestReadNoticeIds.value
        val attachmentStates = _digestAttachmentStates.value
        return trackGroupNoticeDigestWriteJob(normalizedScope, capturedEpoch) { epoch ->
            if (delayMs > 0L) {
                delay(delayMs)
                if (!currentCoroutineContext().isActive) return@trackGroupNoticeDigestWriteJob
                if (session.state.value != ConnectionState.CONNECTED) return@trackGroupNoticeDigestWriteJob
                if (resolveActiveAccountScopeOrNull()?.trim() != normalizedScope) return@trackGroupNoticeDigestWriteJob
            }
            if (groupNoticeDigestCacheStore.currentWriteEpoch(normalizedScope) != epoch) {
                return@trackGroupNoticeDigestWriteJob
            }
            val saved = groupNoticeDigestCacheStore.saveDigest(
                accountScope = normalizedScope,
                liveNotices = live,
                archivedByGroup = summaries,
                groupNames = groupNames,
                readNoticeIds = readIds,
                attachmentStates = attachmentStates,
                lastRefreshedAtMs = lastRefreshedAtMs,
                expectedEpoch = epoch,
            )
            if (saved && currentCoroutineContext().isActive) {
                val snapshot = groupNoticeDigestCacheStore.loadDigest(normalizedScope)
                val context = currentCoroutineContext()
                val _ = groupNoticeDigestCacheStore.publishIfEpochCurrent(normalizedScope, epoch) {
                    synchronized(groupNoticeDigestMemoryLock) {
                        if (context.isActive &&
                            session.state.value == ConnectionState.CONNECTED &&
                            resolveActiveAccountScopeOrNull()?.trim() == normalizedScope &&
                            loadedDigestAccountScope == normalizedScope
                        ) {
                            _cachedGroupNoticeDigest.value = snapshot
                        }
                    }
                }
            }
        }
    }

    fun recordCachedNotecardAsync(
        assetId: UUID,
        accountScope: String? = resolveActiveAccountScopeOrNull(),
    ): Job? {
        val targetScope = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val inv = session.inventory.value
        val matchingItem = inv.items.values
            .asSequence()
            .flatten()
            .firstOrNull { it.assetType == 7 && it.assetId == assetId }
        val folderPath = matchingItem?.let { item ->
            OfflineInventorySnapshotStore.resolveFolderPath(inv, item.parentId)
        }.orEmpty()
        val entry = CachedNotecardIndexEntry(
            itemId = matchingItem?.id?.toString(),
            assetId = assetId.toString(),
            title = matchingItem?.name?.takeIf { it.isNotBlank() } ?: "Notecard",
            folderPath = folderPath,
            lastReadAtMs = System.currentTimeMillis(),
        )
        return trackInventorySnapshotWriteJob(targetScope) { epoch ->
            val _ = offlineInventorySnapshotStore.recordCachedNotecard(
                accountScope = targetScope,
                entry = entry,
                expectedEpoch = epoch,
            )
        }
    }

    private fun clearAccountScopedState() {
        multiHudPersistence.onSessionDisconnected(clearOverrides = true)
        _hudTapMacros.value = emptyList()
        val _ = scope.launch(Dispatchers.IO) {
            val _ = offlineOutboxStore.flushPendingPeers()
        }
        pinnedOutfitIds.value = emptySet()
        outfitTagsByFolder.value = emptyMap()
        outfitColorsByFolder.value = emptyMap()
        outfitWearHistoryByFolder.value = emptyMap()
        session.setUserProtectedFolderIds(emptySet())
        vipFriendIds.value = emptySet()
        session.setVipFriendIds(emptySet())
        contactSetState.value = ContactSetState.EMPTY
        avatarMarkColors.value = emptyMap()
        synchronized(recentPeoplePersistenceLock) {
            recentPeopleBoundAccountScope = null
            lastPersistedRecentAccountScope = null
            lastPersistedRecentPeople = null
        }
        session.clearRecentPeople()
        teleportRallyController.dismissTeleportRally()
        aoProfile.value = AoProfile()
        _aoMouselookActive.value = false
        synchronized(aoLock) {
            aoController.reset()
            aoRuntime.value = AoRuntimeState()
        }
        assetBlacklistStore.clearAll()
        mediaDomainFilterStore.clearAll()
        lindenLedger.reset()
        performanceDeckController.reset()
        landWatchdog.reset()
        parcelAudio.clearAccountScope()
        hopItineraryController.reset()
        roleplayController.resetSessionState()
    }

    private suspend fun switchActiveGridCacheLocked(
        grid: Grid,
        updateLindenSession: Boolean = grid.kind != DestinationKind.LINKPOINT_WORLD,
        clearUntilRelogGroupSnoozes: Boolean = true,
    ) {
        val _ = advanceCacheTopologyEpoch()
        val targetKey = GridCacheKey.fromGrid(grid)
        val effectiveClearUntilRelog = clearUntilRelogGroupSnoozes || targetKey != caches.activeGridKey()
        prefs.activeGridCacheKey = targetKey
        if (updateLindenSession) {
            session.setActiveGrid(grid)
        }
        reloadGridScopedPrefs(
            targetKey = targetKey,
            gridKey = grid.key,
            clearUntilRelogGroupSnoozes = effectiveClearUntilRelog,
        )
        activeGridDisplayLabel.value = grid.label
        if (!updateLindenSession) {
            // A grid-switch job launched while disconnected can land after a fast
            // reconnect; never wipe account state (AO profile, pinned outfits,
            // contacts, blacklist, ledger) out from under a CONNECTED session,
            // whose CONNECTED handler already reloaded it. Pre-connect switches
            // (login, enterWorld) are not CONNECTED, so their clear still runs.
            if (session.state.value != ConnectionState.CONNECTED) {
                clearAccountScopedState()
            }
        }
        if (targetKey == caches.activeGridKey()) {
            activeGridCacheKey.value = targetKey
            return
        }
        cancelPendingLookbookWritesForGrid(caches.activeGridKey())
        outboundChatQueue.clear()
        clearSessionNotifications()
        if (updateLindenSession && session.state.value != ConnectionState.CONNECTED) {
            clearAccountScopedState()
        }
        chatTranslationController.resetSessionState()
        chatIntelligenceController.resetSessionState()
        voiceLiveCaptions.resetForDisconnect()
        mcpPolicy.resetSessionState(reason = "grid_switch", clearAuditLog = true)
        mcpApprovalNotifications.cancelForSessionReset()
        eventReadyKitCoordinator.cancelAll()
        withStreamingCacheResetLocked(
            resetStreamingCache = true,
            audioMode = StreamingCacheResetAudioMode.FULL_RELEASE,
            afterMainTeardown = {
                clearSessionTransientState(userInitiated = false)
                webViewStorage.onGridSwitched(targetKey)
            },
        ) {
            withContext(Dispatchers.IO) {
                backgroundCache.resetPendingWrites()
                try {
                    caches.switchGrid(targetKey)
                } finally {
                    backgroundCache.resetPendingWrites()
                    clearInMemoryAssetCaches(clearStagedSoundFiles = false)
                }
                val newGridRoot = caches.rootDirectory()
                inventorySoundPreview.stop()
                soundController.switchCacheDirectory(File(newGridRoot, "sound_stage"))
                streamingCache.reconfigure(
                    newRootDir = newGridRoot,
                    newStreamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING),
                    newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                    newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING),
                    newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                )
                activeGridCacheKey.value = targetKey
                synchronized(cacheOverviewLock) { cacheOverview.value = caches.overview() }
                backgroundCache.requestSweep(force = false)
            }
        }
    }

    private fun clearInMemoryAssetCaches(clearStagedSoundFiles: Boolean) {
        textures.clear()
        sculpts.clear()
        meshes.clear()
        materials.clear()
        legacyMaterials.clear()
        animations.clear()
        sounds.clear()
        session.settingsAssets.clear()
        session.clearLandmarkAssetCache()
        sharedRenderPool.clear()
        activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
            flushTextures = true,
            flushGeometry = true,
            flushMedia = true,
        )
        streamingCache.clearMemoryCache()
        mapTileLoader.clearMemoryCache()
        _mapTileCacheTrimSignal.value += 1L
        _assetCacheClearGeneration.update { it + 1L }
        if (clearStagedSoundFiles) {
            inventorySoundPreview.stop()
        }
    }

    fun setCacheLocationExternal(external: Boolean) {
        val effectiveExternal = external && hasExternalCacheDir
        val runningLabel =
            if (effectiveExternal) {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_RUNNING_EXTERNAL))
            } else {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_RUNNING_INTERNAL))
            }
        val successMessage =
            if (effectiveExternal) {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVED_EXTERNAL))
            } else {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVED_INTERNAL))
            }
        val alreadyActiveMessage =
            if (effectiveExternal) {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_ALREADY_EXTERNAL))
            } else {
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_ALREADY_INTERNAL))
            }
        val _ = cacheOperationCoordinator.launchGuarded(
            runningLabel = runningLabel,
            failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_MOVE_FAILED)),
        ) {
            gridCacheMutex.withLock {
                val result = applyCacheLocationLocked(effectiveExternal)
                if (!result.changed) {
                    alreadyActiveMessage
                } else if (result.cleanupWarnings.isEmpty()) {
                    successMessage
                } else {
                    "$successMessage (${result.cleanupWarnings.joinToString("; ")})"
                }
            }
        }
    }

    suspend fun applyCacheLocationLocked(
        requestedExternal: Boolean,
        updateOverview: Boolean = true,
    ): CacheLocationChangeResult {
        val _ = advanceCacheTopologyEpoch()
        val effectiveExternal = requestedExternal && hasExternalCacheDir
        val newRoot = resolveCacheRootPath(effectiveExternal)
        if (newRoot.absolutePath == caches.baseRootDirectory().absolutePath) {
            val result = caches.configureLocation(
                newRootDir = newRoot,
                isExternal = effectiveExternal,
                clearOldLocation = false,
            )
            prefs.cacheLocationExternal = effectiveExternal
            if (updateOverview) {
                val _ = runCatching { publishCacheOverview(caches.overview()) }
            }
            return result
        }
        return withStreamingCacheResetLocked(resetStreamingCache = true) {
            try {
                backgroundCache.resetPendingWrites()
                val streamingLimitBytes = caches.bucketLimitBytes(CacheBucket.STREAMING)
                val downloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS)
                val streamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
                val downloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS)
                val result = caches.configureLocation(
                    newRootDir = newRoot,
                    isExternal = effectiveExternal,
                    clearOldLocation = true,
                    onBeforeDeleteOldRoot = { nextGridRoot ->
                        inventorySoundPreview.stop()
                        soundController.switchCacheDirectory(File(nextGridRoot, "sound_stage"))
                        streamingCache.reconfigure(
                            newRootDir = nextGridRoot,
                            newStreamingLimitBytes = streamingLimitBytes,
                            newDownloadsLimitBytes = downloadsLimitBytes,
                            newStreamingEnabled = streamingEnabled,
                            newDownloadsEnabled = downloadsEnabled,
                        )
                    },
                )
                prefs.cacheLocationExternal = effectiveExternal
                result
            } finally {
                if (updateOverview) {
                    val _ = runCatching { publishCacheOverview(caches.overview()) }
                }
            }
        }
    }

    fun setCacheBucketEnabled(bucket: CacheBucket, enabled: Boolean) {
        prefs.setCacheBucketEnabled(bucket, enabled)
        trackGridCacheJob(
            scope.launch(Dispatchers.IO) {
                gridCacheMutex.withLock {
                    caches.setBucketEnabled(bucket, enabled)
                    val newRoot = caches.rootDirectory()
                    val newStreamingLimit = caches.bucketLimitBytes(CacheBucket.STREAMING)
                    val newStreamingEnabled = caches.isBucketEnabled(CacheBucket.STREAMING)
                    val needsStreamReset = streamingCache.willResetStreamingCache(
                        newRootDir = newRoot,
                        newStreamingLimitBytes = newStreamingLimit,
                        newStreamingEnabled = newStreamingEnabled,
                    )
                    withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                        streamingCache.reconfigure(
                            newRootDir = newRoot,
                            newStreamingLimitBytes = newStreamingLimit,
                            newDownloadsLimitBytes = caches.bucketLimitBytes(CacheBucket.DOWNLOADS),
                            newStreamingEnabled = newStreamingEnabled,
                            newDownloadsEnabled = caches.isBucketEnabled(CacheBucket.DOWNLOADS),
                        )
                        caches.enforceGlobalBudget()
                        publishCacheOverview(caches.overview())
                    }
                }
            },
        )
    }

    fun clearCacheBucket(bucket: CacheBucket) {
        val targetKey = activeGridCacheKey.value
        val _ = cacheOperationCoordinator.launchGuarded(
            runningLabel =
            cacheOperationMessage(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING),
                cacheBucketLabel(bucket),
            ),
            failureFallback =
            cacheOperationMessage(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED),
                cacheBucketLabel(bucket),
            ),
        ) {
            gridCacheMutex.withLock {
                if (targetKey != caches.activeGridKey()) {
                    return@withLock cacheOperationMessage(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SKIPPED),
                        cacheBucketLabel(bucket),
                    )
                }
                val needsStreamReset = bucket == CacheBucket.STREAMING
                withStreamingCacheResetLocked(resetStreamingCache = needsStreamReset) {
                    try {
                        backgroundCache.resetPendingWrites()
                        if (bucket == CacheBucket.SOUNDS) {
                            inventorySoundPreview.stop()
                        }
                        caches.clearBucket(bucket)
                        cacheOperationMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS),
                            cacheBucketLabel(bucket),
                        )
                    } finally {
                        when (bucket) {
                            CacheBucket.SOUNDS -> {
                                sounds.clear()
                            }

                            CacheBucket.TEXTURES -> {
                                textures.clear()
                                sharedRenderPool.clear()
                                activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                                    flushTextures = true,
                                    flushGeometry = false,
                                    flushMedia = true,
                                )
                                _assetCacheClearGeneration.update { it + 1L }
                            }

                            CacheBucket.MESHES_ASSETS -> {
                                meshes.clear()
                                sculpts.clear()
                                animations.clear()
                                session.settingsAssets.clear()
                                session.clearLandmarkAssetCache()
                                sharedRenderPool.clear()
                                activeRenderEngineRegistry.dispatchInvalidateGpuCaches(flushTextures = false, flushGeometry = true)
                                _assetCacheClearGeneration.update { it + 1L }
                            }

                            CacheBucket.GLTF_ASSETS -> {
                                materials.clear()
                                legacyMaterials.clear()
                                sharedRenderPool.splitSpecularPackCache.clear()
                                sharedRenderPool.splitTransmissionThicknessPackCache.clear()
                                activeRenderEngineRegistry.dispatchInvalidateGpuCaches(flushTextures = true, flushGeometry = false)
                                _assetCacheClearGeneration.update { it + 1L }
                            }

                            CacheBucket.DOWNLOADS -> {
                                streamingCache.clearMemoryCache()
                                mapTileLoader.clearMemoryCache()
                                _mapTileCacheTrimSignal.value += 1L
                            }

                            CacheBucket.STREAMING -> Unit
                        }
                        val _ = runCatching { publishCacheOverview(caches.overview()) }
                    }
                }
            }
        }
    }

    /** Clear all cache buckets and ephemeral session caches for the currently active grid only, leaving other grids intact. */
    fun clearAllCaches() {
        val targetKey = activeGridCacheKey.value
        val gridLabel = activeGridDisplayLabel.value
        val _ = cacheOperationCoordinator.launchGuarded(
            runningLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING), gridLabel),
            failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED), gridLabel),
        ) {
            gridCacheMutex.withLock {
                clearGridCacheLocked(targetKey)
            }
            cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS), gridLabel)
        }
    }

    private suspend fun clearActiveGridCachesLocked() {
        val _ = advanceCacheTopologyEpoch()
        val activeKey = caches.activeGridKey()
        cancelPendingAppSearchSyncsForGrid(activeKey)
        withStreamingCacheResetLocked(resetStreamingCache = true) {
            try {
                withContext(Dispatchers.Main) {
                    webViewStorage.clearGridStorage(activeKey)
                }
                backgroundCache.resetPendingWrites()
                inventorySoundPreview.stop()
                chatTranslationController.resetSessionState()
                chatIntelligenceController.resetSessionState()
                try {
                    caches.clearAll()
                } finally {
                    clearInMemoryAssetCaches(clearStagedSoundFiles = true)
                }
                cancelPendingLookbookWritesForGrid(activeKey)
                val _ = outfitLookbookStore.clearGrid(activeKey)
                val _ = snapshotJournalStore.clearThumbnailsForGrid(activeKey)
                val _ = trackJournalStore.clearGrid(activeKey)
                cancelPendingInventorySnapshotWritesForGrid(activeKey)
                offlineInventorySnapshotStore.clearGrid(activeKey)
                cancelPendingGroupNoticeDigestWritesForGrid(activeKey)
                val _ = groupNoticeDigestCacheStore.clearGrid(activeKey)
                clearInMemoryGroupNoticeDigest()
                parcelAudio.clearInMemoryTrackJournalIfGridMatches(activeKey)
                prefs.clearGridSessionCaches(activeKey)
                clearInMemoryRecentPeopleForPurgedStorage()
                val _ = appSearchIndexManager.clearGrid(activeKey)
                recentTeleportLocations.value = prefs.loadRecentTeleportLocations(prefs.gridKey)
                lastSyncedMaturityRating.value = prefs.loadLastSyncedMaturityRating(activeKey)
                cachedFavoritesRevision.value += 1L
                refreshOutfitLookbookState(syncAppSearch = false)
            } finally {
                val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
                val _ = runCatching { publishCacheOverview(caches.overview()) }
            }
        }
    }

    /** Clear cached data and ephemeral session caches across ALL grids (active + inactive grids + any legacy un-namespaced caches). */
    fun clearAllGridCaches() {
        val _ = cacheOperationCoordinator.launchGuarded(
            runningLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_RUNNING)),
            failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_FAILED)),
        ) {
            gridCacheMutex.withLock {
                val _ = advanceCacheTopologyEpoch()
                cancelAllPendingAppSearchSyncsAndJoin()
                withStreamingCacheResetLocked(resetStreamingCache = true) {
                    try {
                        withContext(Dispatchers.Main) {
                            webViewStorage.clearAllGridsStorage()
                        }
                        backgroundCache.resetPendingWrites()
                        inventorySoundPreview.stop()
                        chatTranslationController.resetSessionState()
                        chatIntelligenceController.resetSessionState()
                        try {
                            caches.clearAllGrids()
                        } finally {
                            clearInMemoryAssetCaches(clearStagedSoundFiles = true)
                        }
                        cancelAllPendingLookbookWrites()
                        val _ = outfitLookbookStore.clearAllGrids()
                        val _ = snapshotJournalStore.clearAllThumbnails()
                        val _ = trackJournalStore.clearAllGrids()
                        cancelAllPendingInventorySnapshotWrites()
                        offlineInventorySnapshotStore.clearAllGrids()
                        cancelAllPendingGroupNoticeDigestWrites()
                        val _ = groupNoticeDigestCacheStore.clearAllGrids()
                        clearInMemoryGroupNoticeDigest()
                        parcelAudio.clearInMemoryTrackJournal()
                        prefs.clearAllGridSessionCaches()
                        clearInMemoryRecentPeopleForPurgedStorage()
                        val _ = appSearchIndexManager.clearAll()
                        val _ = chatTranslationController.clearNonTargetLanguagePacks()
                        val _ = if (updatesDelegate.isInitialized()) {
                            updates.clearIdleUpdateApks()
                        } else {
                            UpdateController.reclaimUpdateApks(
                                updatesDir = File(app.cacheDir, "updates"),
                                bytesToFree = Long.MAX_VALUE,
                            )
                        }
                        val _ = AutoBugReporter.reclaimSharedExports(
                            sharedDir = File(app.cacheDir, "shared"),
                            bytesToFree = Long.MAX_VALUE,
                            bypassGraceWindow = true,
                        )
                        val _ = uiSounds.reclaimCachedWavs(Long.MAX_VALUE)
                        val activeUpload = pendingInboundUpload.value
                        val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
                        val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
                        val _ = InboundShareStager.cleanupStaleFiles(
                            cacheDir = app.cacheDir,
                            keepFilePath = activeStagedPath,
                            keepDirPath = activeBatchDir,
                        )
                        val _ = BulkUploadSpooler.cleanupStaleDirs(
                            cacheDir = app.cacheDir,
                            keepDirPath = activeBulkUploadSpoolDirPath,
                        )
                        val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
                        val _ = OfflineColladaExportHelper.cleanupStaleFiles(
                            cacheDir = app.cacheDir,
                            keepFilePath = activeColladaStagedExportPath,
                        )
                        recentTeleportLocations.value = emptyList()
                        lastSyncedMaturityRating.value = ""
                        cachedFavoritesRevision.value += 1L
                        refreshOutfitLookbookState(syncAppSearch = false)
                        cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_ALL_SUCCESS))
                    } finally {
                        val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
                        val _ = runCatching { publishCacheOverview(caches.overview()) }
                    }
                }
            }
        }
    }

    /**
     * Clear cached data and ephemeral session caches for a single grid identified by [gridKey].
     * Evaluates [AssetCacheManager.activeGridKey] inside [Dispatchers.IO] under [gridCacheMutex]
     * so UI callers never block on `AssetCacheManager.lock` and active-grid checks never race with
     * concurrent grid switches: clears the active grid via [clearActiveGridCachesLocked] when
     * [gridKey] matches the active grid, or deletes only the inactive grid directory, its WebView
     * profile, and its session caches without disturbing active caches or media otherwise.
     */
    fun clearGridCache(gridKey: String) {
        val targetKey = GridCacheKey.sanitize(gridKey)
        val gridLabel = resolveGridDisplayLabel(targetKey)
        val clearingLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_RUNNING), gridLabel)
        if (!cacheOperationCoordinator.tryBegin(clearingLabel)) return
        val job = scope.launch(Dispatchers.IO) {
            cacheOperationCoordinator.runAcquired(
                failureFallback = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_FAILED), gridLabel),
            ) {
                gridCacheMutex.withLock {
                    clearGridCacheLocked(targetKey)
                }
                cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_CLEAR_SUCCESS), gridLabel)
            }
        }
        cacheOperationCoordinator.bindCompletion(job)
    }

    private suspend fun clearGridCacheLocked(targetKey: String) {
        val _ = advanceCacheTopologyEpoch()
        if (targetKey == caches.activeGridKey()) {
            clearActiveGridCachesLocked()
            return
        }
        cancelPendingAppSearchSyncsForGrid(targetKey)
        try {
            withContext(Dispatchers.Main) {
                webViewStorage.clearGridStorage(targetKey)
            }
            caches.clearGrid(targetKey)
            cancelPendingLookbookWritesForGrid(targetKey)
            val _ = outfitLookbookStore.clearGrid(targetKey)
            val _ = snapshotJournalStore.clearThumbnailsForGrid(targetKey)
            val _ = trackJournalStore.clearGrid(targetKey)
            cancelPendingInventorySnapshotWritesForGrid(targetKey)
            offlineInventorySnapshotStore.clearGrid(targetKey)
            cancelPendingGroupNoticeDigestWritesForGrid(targetKey)
            val _ = groupNoticeDigestCacheStore.clearGrid(targetKey)
            clearInMemoryGroupNoticeDigestIfGridMatches(targetKey)
            parcelAudio.clearInMemoryTrackJournalIfGridMatches(targetKey)
            prefs.clearGridSessionCaches(targetKey)
            cachedFavoritesRevision.value += 1L
            val _ = appSearchIndexManager.clearGrid(targetKey)
            refreshOutfitLookbookState(syncAppSearch = false)
        } finally {
            val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
    }

    /**
     * Resolve a human-readable display label for a per-grid cache directory key, matching built-in
     * presets and saved [customGrids] before falling back to [gridKey].
     */
    fun resolveGridDisplayLabel(gridKey: String): String = resolveGridCacheDisplayLabel(gridKey, customGrids.value)

    fun setCacheAutoPurgeEnabled(enabled: Boolean) = setCacheAutoPurgeEnabledImpl(enabled)

    fun setCacheMinFreeDiskMb(minFreeMb: Int) = setCacheMinFreeDiskMbImpl(minFreeMb)

    fun runBackgroundCacheMaintenanceNow() = runBackgroundCacheMaintenanceNowImpl()

    fun configureAutoReconnectContextForTesting(grid: Grid, name: String, secret: String) {
        retainedGrid = grid
        retainedName = name
        retainedSecret = secret
        userWantsConnected = true
        prefs.autoReconnect = true
        autoReconnect.value = true
    }

    private fun canAutoReconnect(): Boolean {
        val grid = retainedGrid ?: return false
        val secret = retainedSecret.ifEmpty { prefs.savedPassword(grid.key, retainedName) }
        val hasLocalSecret = grid.key == Grid.LOCAL.key && LocalGridRuntime.activeSecret() != null
        return canAutoReconnectCredentials(
            grid = grid,
            name = retainedName,
            secret = secret,
            hasLocalSecret = hasLocalSecret,
        )
    }

    private fun isAutoReconnectActive(): Boolean = isAutoReconnectStateActive(autoReconnectState.value)

    private fun stopViewerService() {
        clearForegroundServiceTimeoutState()
        backgroundKeepaliveScheduler.cancel()
        connectivityObserver?.stop()
        powerAndWifiLocks.releaseAll()
        ViewerService.markStopPending()
        val _ = runCatching { app.stopService(Intent(app, ViewerService::class.java)) }
    }

    /**
     * Lumiya Reconnect(): after an unexpected disconnect, re-login at "last"
     * with the retained credentials using bounded exponential backoff (up to 10 attempts).
     * Pauses while offline, wakes early on network handover, and stops on explicit
     * logout, MFA demand, or success while keeping [ViewerService] alive throughout.
     */
    private fun scheduleAutoReconnect() {
        val grid = retainedGrid ?: return
        val name = retainedName
        val secret = retainedSecret.ifEmpty { prefs.savedPassword(grid.key, name) }
        val remember = retainedRemember
        val hasLocalSecret = grid.key == Grid.LOCAL.key && LocalGridRuntime.activeSecret() != null
        if (!canAutoReconnectCredentials(grid, name, secret, hasLocalSecret)) return
        connectivityObserver?.start()
        autoReconnectController.start(
            shouldContinue = {
                userWantsConnected &&
                    autoReconnect.value &&
                    session.state.value != ConnectionState.CONNECTED
            },
            onAttemptStarting = { attempt, maxAttempts ->
                bugReporter.recordBreadcrumb("session", "Auto-reconnect attempt $attempt/$maxAttempts")
            },
            attemptReconnect = {
                if (!userWantsConnected || session.state.value != ConnectionState.DISCONNECTED) {
                    return@start if (session.state.value == ConnectionState.CONNECTED) {
                        ReconnectAttemptResult.CONNECTED
                    } else {
                        ReconnectAttemptResult.ABORT
                    }
                }
                powerAndWifiLocks.withWakeLock("auto_reconnect_attempt") {
                    val previousLoginJob = loginJob
                    login(
                        grid = grid,
                        name = name,
                        password = secret,
                        remember = remember,
                        start = "last",
                        mfaToken = "",
                        savePassword = prefs.savePasswordEnabled,
                        tosAccepted = true,
                        isAutoReconnect = true,
                    )
                    val attemptLoginJob = loginJob?.takeIf { it !== previousLoginJob }
                    awaitReconnectAttempt(
                        userWantsConnected = _userWantsConnected,
                        connectionState = session.state,
                        loginUiState = loginUi,
                        onNeedsMfa = {
                            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                            stopViewerService()
                            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                                clearSessionNotifications()
                            }
                            session.clearReconnectSnapshot()
                            session.clearVoiceContinuity()
                            chatTranslationController.resetSessionState()
                            chatIntelligenceController.resetSessionState()
                            parcelAudio.resetMeteredAudioOverride()
                            parcelAudio.clearReconnectMediaContinuity()
                            clearUntilRelogGroupSnoozes()
                        },
                        onPermanentFailure = {
                            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                            stopViewerService()
                            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                                clearSessionNotifications()
                            }
                            session.clearReconnectSnapshot()
                            session.clearVoiceContinuity()
                            chatTranslationController.resetSessionState()
                            chatIntelligenceController.resetSessionState()
                            parcelAudio.resetMeteredAudioOverride()
                            parcelAudio.clearReconnectMediaContinuity()
                            clearUntilRelogGroupSnoozes()
                        },
                        onTimeoutCleanup = {
                            val _ = cleanupCancelledReconnectAttempt(
                                attemptLoginJob = attemptLoginJob,
                                currentLoginJob = { loginJob },
                                clearLoginJobIfSame = { target ->
                                    if (loginJob === target) {
                                        loginJob = null
                                    }
                                },
                                connectionState = { session.state.value },
                                cancelSessionConnection = {
                                    session.cancelConnection(preserveReconnectState = true)
                                },
                                resetLoginUi = {
                                    loginUi.value = LoginUi.Idle
                                },
                            )
                        },
                    )
                }
            },
            onExhausted = { attempts ->
                bugReporter.recordBreadcrumb("session", "Auto-reconnect gave up after $attempts attempts")
                val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                if (session.state.value == ConnectionState.DISCONNECTED) {
                    stopViewerService()
                }
                backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                    clearSessionNotifications()
                }
                session.clearReconnectSnapshot()
                session.clearVoiceContinuity()
                chatTranslationController.resetSessionState()
                chatIntelligenceController.resetSessionState()
                parcelAudio.resetMeteredAudioOverride()
                parcelAudio.clearReconnectMediaContinuity()
                clearUntilRelogGroupSnoozes()
            },
        )
    }

    /** Routes a tapped background notification deep link to the target chat thread or drawer. */
    fun handleNotificationDeepLink(deepLink: NotificationDeepLink) {
        applyNotificationDeepLink(
            deepLink = deepLink,
            knownName = session::knownName,
            knownGroupName = { gid -> session.groups.value.firstOrNull { it.id == gid }?.name },
            knownConferenceName = { sid -> session.conferenceSessions.value[sid]?.title },
            openPrivateIm = { targetId, label ->
                imTarget.value = targetId to label
                backgroundNotifications.clearPrivateIm(targetId)
            },
            openConferenceChat = { sessionId, label ->
                conferenceTarget.value = sessionId to label
                backgroundNotifications.clearConferenceChat(sessionId)
            },
            openGroupChat = { groupId, label, showNotices ->
                if (showNotices) {
                    groupNoticeTarget.value = groupId
                }
                groupTarget.value = groupId to label
                backgroundNotifications.clearGroupChat(groupId)
            },
            openLocalChat = {
                chatTabTarget.value = (++chatNavSeq) to 0
                requestAppNavigation(tab = "CHAT")
                backgroundNotifications.clearLocalChat()
            },
            openChatTab = { tabMode ->
                chatTabTarget.value = (++chatNavSeq) to tabMode
                requestAppNavigation(tab = "CHAT")
            },
            openWorldAlerts = { openNotificationDrawer() },
            openMcpControlCenter = {
                if (session.state.value == ConnectionState.DISCONNECTED) {
                    requestAppNavigation(startupOverlay = "MCP_AGENT")
                } else {
                    requestAppNavigation(tab = "MORE", moreScreen = "MCP_AGENT")
                }
            },
            openAltMonitor = { openAltMonitorSheet() },
            residentFallback = ViewerHostBridge.getString(app, ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT),
            conferenceFallback = ViewerHostBridge.getString(app, ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE),
            groupFallback = ViewerHostBridge.getString(app, ViewerHostStringKey.NOTIF_FALLBACK_GROUP),
        )
        if (deepLink.reconnect) {
            when (session.state.value) {
                ConnectionState.RECONNECTING -> retryActiveRecovery()

                ConnectionState.DISCONNECTED -> {
                    userWantsConnected = true
                    autoReconnectController.resetIfExhausted()
                    scheduleAutoReconnect()
                }

                else -> Unit
            }
        }
    }

    /**
     * Persists incoming group notices to the chat log store (always active when chat logging is
     * enabled, regardless of foreground or Do Not Disturb state) and forwards them to
     * [backgroundNotifications].
     */
    private fun startGroupNoticeChatLogging() {
        scope.launch(Dispatchers.IO) {
            val seenNoticeIds = HashSet<UUID>()
            var firstEmission = true
            session.groupNotices.collect { notices ->
                if (notices.isEmpty()) {
                    seenNoticeIds.clear()
                    firstEmission = false
                    return@collect
                }
                if (firstEmission) {
                    firstEmission = false
                    for (n in notices) seenNoticeIds.add(n.id)
                    return@collect
                }
                val account = activeAccountKey()
                val legacyAccount = legacyActiveAccountKey()
                for (notice in notices) {
                    if (!seenNoticeIds.add(notice.id)) continue
                    if (chatLogsEnabled.value) {
                        val groupLabel = notice.groupName.takeIf { it.isNotBlank() && it != "—" } ?: "Group"
                        val logText = buildString {
                            if (notice.subject.isNotBlank()) append("[Notice] ").append(notice.subject.trim())
                            if (notice.body.isNotBlank()) {
                                if (isNotEmpty()) append(" — ")
                                append(notice.body.trim())
                            }
                        }
                        if (logText.isNotEmpty()) {
                            chatLogStore.append(
                                account,
                                ChatLogRecord(
                                    timestampMs = notice.timestampMs,
                                    channelKey = "group_${notice.groupId}",
                                    channelLabel = "Group · $groupLabel",
                                    senderName = notice.senderName.ifBlank { groupLabel },
                                    message = logText,
                                    outgoing = false,
                                ),
                                legacyAccountKey = legacyAccount,
                            )
                        }
                    }
                    backgroundNotifications.onIncomingGroupNotice(notice)
                }
            }
        }
    }

    /**
     * Routes live [app.linkpoint.core.model.RadarPresenceEvent] transitions into Local Chat system
     * notices, non-modal floating toasts, and optional background notifications while enforcing
     * zone toggles, mute lists, RLVa `canShowNames()`/`canShowLocation()`, and Do Not Disturb.
     */
    private fun startRadarPresenceAlertRouting() {
        val _ = scope.launch {
            session.radarPresenceEvents.collect { event ->
                if (RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = session.mutedIds.value,
                        chatRangeEnabled = radarAlertChatRange.value,
                        drawDistanceEnabled = radarAlertDrawDistance.value,
                        regionEnabled = radarAlertRegion.value,
                    )
                ) {
                    return@collect
                }
                val rlvaActive = rlvaEnabled.value
                val canShowNames = !rlvaActive || session.rlva.canShowNames()
                val canShowLocation = !rlvaActive || session.rlva.canShowLocation()
                val strings = RadarAlertStrings.fromContext(app)
                val message = RadarAlertFormatter.formatMessage(
                    event = event,
                    canShowNames = canShowNames,
                    canShowLocation = canShowLocation,
                    strings = strings,
                )
                if (radarAlertLocalChat.value) {
                    session.appendSystemMessage(message)
                }
                if (radarAlertToast.value && appInForeground.value && !session.doNotDisturb.value) {
                    notificationPresentation.enqueueRadarAlertToast(
                        NotificationRecord(
                            id = "radar_${event.avatarId}_${event.zone}_${event.transition}_${event.timestampMs}",
                            category = NotificationCategory.ALERTS,
                            kind = NotificationKind.SIMULATOR_ALERT,
                            title = strings.title,
                            body = message,
                            timestampMs = event.timestampMs,
                            modal = false,
                            senderId = event.avatarId.toString(),
                        ),
                    )
                }
                if (notifyRadarAlerts.value && !appInForeground.value && !session.doNotDisturb.value) {
                    val alertKey = "radar:${event.avatarId}:${event.zone}:${event.transition}:${event.timestampMs}"
                    backgroundNotifications.onRadarPresenceAlert(
                        alertKey = alertKey,
                        summaryLine = message,
                        timestampMs = event.timestampMs,
                    )
                }
            }
        }
    }

    private fun clearSessionTransientState(userInitiated: Boolean) {
        if (userInitiated) {
            userInitiatedLogout = true
            lastDisconnectNotice.value = null
            chatDrafts.clearAll()
            scriptEditorDrafts.clear()
            chatSentHistory.clearAll()
            dismissedImThreads.clearAll()
            chatNavigationState.clearAll()
            pendingInboundTextShare.value = null
        }
        quickRoutineRunner.stop("Session ended")
        shutdownLocalHandoffSourceServer()
        mcpPolicy.resetSessionState(
            reason = if (userInitiated) "session_logout_or_switch" else "session_reset",
            clearAuditLog = true,
        )
        mcpApprovalNotifications.cancelForSessionReset()
        outboundChatQueue.clear()
        activeBeacon.value = null
        focusCameraTarget.value = null
        clearDiagnosticOverlays()
        paymentTarget.value = null
        profileTarget.value = null
        pendingTabReturnPreserve.value = null
        pendingMorePush.value = null
        imTarget.value = null
        inventoryShareTarget.value = null
        pendingChatDropPayload.value = null
        inventoryShareFeedback.value = null
        pendingInventoryReveal.value = null
        pendingBuildStudioEdit.value = null
        pendingDesktopBuildCommand.value = null
        buildUndoRedoAvailability.value = BuildUndoRedoAvailability()
        abuseReportTarget.value = null
        groupTarget.value = null
        conferenceTarget.value = null
        groupNoticeTarget.value = null
        peopleHubTab.value = null
        pendingTeleportPrompt.value = null
        pendingCrossGridReminderTeleport.value = null
        pendingMapDestination.value = null
        pendingChatCommandPrompt.value = null
        pendingRoutineTrigger.value = null
        pendingEepEditorSettingsItem.value = null
        pendingOpenEepEditor.value = false
        pendingOpenLinkManager.value = null
        lastCapturedSnapshot.value = null
        groupInspectorJob?.cancel()
        groupInspectorState.value = null
        parcelInspectorJob?.cancel()
        parcelInspectorState.value = null
        pendingAgentActionPrompt.value = null
        pendingObjectImInfo.value = null
        experienceInspectorJob?.cancel()
        experienceInspectorState.value = null
        classifiedInspectorJob?.cancel()
        classifiedInspectorState.value = null
        eventInspectorJob?.cancel()
        eventInspectorState.value = null
        pendingUnsupportedUriNotice.value = null
        notificationDrawerOpen.value = false
        placesDrawerOpen.value = false
        if (session.state.value == ConnectionState.DISCONNECTED &&
            (session.inventory.value.folders.isNotEmpty() || session.inventory.value.rootId != null)
        ) {
            val resetGrid = resolveActiveGrid().takeIf { it.kind != DestinationKind.LINKPOINT_WORLD }
                ?: Grid.AGNI
            session.setActiveGrid(resetGrid)
        }
        clearAccountScopedState()
        parcelAudio.resetMeteredAudioOverride()
        parcelAudio.clearReconnectMediaContinuity()
        clearUntilRelogGroupSnoozes()
        pendingMapRegionQuery.value = null
        clearSessionNotifications()
        privacyShieldController.resetTransientNotices()
        chatTranslationController.resetSessionState()
        chatIntelligenceController.resetSessionState()
        voiceLiveCaptions.resetForDisconnect()
        silencedIncomingCallId.value = null
        incomingCallRingtone.stop()
        VoiceCallNotifications.dismissIncomingCall(app)
        subViews.reset()
        buildTransformClipboard.value = BuildTransformClipboard()
        buildShapeClipboard.value = BuildShapeClipboard()
        inventoryClipboard.value = emptyList()
        inventoryNavigation.reset()
        inventoryUndoCoordinator.clear()
        avatarPoserController.clearLiveAlignmentScope()
        inventoryPaneCoordinator.clear()
        layoutPackController.closeAllInventoryFloaters()
        appearanceDraft.reset(selfId = null, appearance = null)
        appearanceBomPreview.clearAll()
        clearAllSessionLocalPreviews()
        TerrainComposition.clearNoiseCache()
        WorldPicker.trimMemory(aggressive = true)
    }

    private fun clearSessionNotifications() {
        notificationPresentation.reset()
        backgroundNotifications.cancelPrimaryBackgroundNotifications()
    }

    fun logout() {
        val signedOutScope = activeAccountKey()
        val logoffEpochSec = (System.currentTimeMillis() / 1000L).coerceAtLeast(1L)
        prefs.setLastLogoffEpochSec(signedOutScope, logoffEpochSec)
        userWantsConnected = false
        retainedGrid = null
        retainedSecret = ""
        retainedRemember = false
        autoReconnectController.cancel()
        loginJob?.cancel()
        loginJob = null
        loginUi.value = LoginUi.Idle
        refreshActiveGrid()
        session.clearRetainedChat()
        parcelAudio.clearReconnectMediaContinuity()
        clearSessionTransientState(userInitiated = true)
        scheduleAppSearchClearAccount(signedOutScope)
        logoutJob = scope.launch {
            withContext(Dispatchers.Main) {
                parcelAudio.releaseMediaSession()
                ViewerService.syncMediaNotification(
                    context = app,
                    mediaSession = null,
                    metadata = null,
                    isPlaying = false,
                    masterMuted = false,
                )
            }
            session.logout()
            stopSessionForegroundService()
            val resolvedCacheKey = GridCacheKey.fromGrid(resolveActiveGrid())
            if (resolvedCacheKey != caches.activeGridKey() || resolvedCacheKey != prefs.activeGridCacheKey) {
                activateGrid()
            }
        }
    }

    /**
     * Triggers graceful [logout] for an authenticated local-network handoff release request and
     * suspends until [ViewerSession.logout] finishes (awaiting `Incoming.LogoutReply`) or
     * [timeoutMs] elapses.
     */
    suspend fun logoutForHandoff(timeoutMs: Long = 4_500L): Boolean {
        if (session.state.value == ConnectionState.DISCONNECTED) return true
        bugReporter.recordBreadcrumb("handoff", "Graceful logout requested by local handoff peer")
        val existingJob = logoutJob
        val job = when {
            existingJob?.isActive == true -> existingJob

            session.state.value == ConnectionState.LOGGING_OUT -> null

            else -> {
                logout()
                logoutJob
            }
        }
        val completed = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            if (job != null) {
                job.join()
            } else {
                val _ = session.state.first { it == ConnectionState.DISCONNECTED }
            }
            true
        } ?: false
        return completed && session.state.value == ConnectionState.DISCONNECTED
    }

    fun openPaymentModal(target: PaymentTarget) {
        paymentTarget.value = target
    }

    fun dismissPaymentModal() {
        paymentTarget.value = null
    }

    /** Open the unified full-screen resident profile for [id]. */
    fun openProfile(id: UUID, name: String) {
        profileTarget.value = id to name.ifBlank { session.knownName(id) ?: "Resident" }
        notificationDrawerOpen.value = false
        placesDrawerOpen.value = false
        val _ = requestAppNavigation(
            tab = "MORE",
            moreScreen = "PROFILE",
            zenMode = false,
            preserveReturnDestination = true,
            pushMoreScreen = true,
        )
    }

    /** Open the signed-in resident's own unified full-screen profile. */
    fun openOwnProfile() {
        val self = session.selfId ?: return
        val label = session.selfName?.takeIf { it.isNotBlank() } ?: session.knownName(self) ?: "My Profile"
        openProfile(self, label)
    }

    fun dismissProfile() {
        profileTarget.value = null
    }

    /** Target resident for [app.linkpoint.viewer.ui.InventorySharePickerSheet]. */
    data class InventoryShareTarget(
        val recipientId: UUID,
        val recipientName: String,
    )

    /** Status feedback emitted after an inventory share attempt completes. */
    data class InventoryShareFeedback(
        val recipientId: UUID,
        val message: String,
        val isError: Boolean = false,
        val seq: Long = 0L,
    )

    /**
     * Open the shared inventory share picker sheet targeting [recipientId] when connected to a
     * simulator and targeting another resident (never self or `NULL_UUID`).
     */
    fun openInventorySharePicker(recipientId: UUID, recipientName: String) {
        if (session.state.value != ConnectionState.CONNECTED) return
        if (recipientId == Messages.NULL_UUID || recipientId == session.selfId) return
        if (rlvaEnabled.value && !session.rlva.canOpenInventory()) {
            reportInventoryShareFeedback(
                recipientId = recipientId,
                message = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)),
                isError = true,
            )
            return
        }
        if (rlvaEnabled.value && !session.rlva.canShare(recipientId)) {
            reportInventoryShareFeedback(
                recipientId = recipientId,
                message = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED)),
                isError = true,
            )
            return
        }
        val resolvedName = recipientName.ifBlank { session.knownName(recipientId) ?: "Resident" }
        inventoryShareTarget.value = InventoryShareTarget(
            recipientId = recipientId,
            recipientName = resolvedName,
        )
    }

    fun dismissInventorySharePicker() {
        inventoryShareTarget.value = null
    }

    fun reportInventoryShareFeedback(
        recipientId: UUID,
        message: String,
        isError: Boolean = false,
    ) {
        inventoryShareFeedbackSeq += 1L
        inventoryShareFeedback.value = InventoryShareFeedback(
            recipientId = recipientId,
            message = message,
            isError = isError,
            seq = inventoryShareFeedbackSeq,
        )
    }

    /** Pre-filled target context for [app.linkpoint.viewer.ui.ReportAbuseDialog]. */
    data class AbuseReportTarget(
        val abuserId: UUID? = null,
        val abuserName: String? = null,
        val objectId: UUID? = null,
        val objectName: String? = null,
        val position: Vec3? = null,
        val regionName: String? = null,
        val regionId: UUID? = null,
    )

    /** Open the Report Abuse dialog with optional pre-populated offender, object, and location metadata. */
    fun openAbuseReport(target: AbuseReportTarget = AbuseReportTarget()) {
        val currentRegion = session.region.value
        val resolvedPos = target.position ?: session.agentPosition.value
        val resolvedRegionName = target.regionName?.takeIf { it.isNotBlank() } ?: currentRegion?.name
        val resolvedRegionId = target.regionId ?: currentRegion?.regionId
        abuseReportTarget.value = target.copy(
            position = resolvedPos,
            regionName = resolvedRegionName,
            regionId = resolvedRegionId,
        )
    }

    fun dismissAbuseReport() {
        abuseReportTarget.value = null
    }

    /**
     * Capture the current 3D viewport (or reuse the latest cached viewport snapshot) and encode it
     * to JPEG2000 (`.j2c`) via [SnapshotCapture] and [app.linkpoint.core.image.J2kEncoder].
     */
    suspend fun captureAbuseReportScreenshotJ2k(maxDimension: Int = 512): ByteArray? {
        val bundle = captureFullSceneForBugReport(
            includeScene = false,
            includeSnapshot = true,
            resolveMissingNames = false,
        )
        val snap = bundle.snapshot ?: return null
        return SnapshotCapture.encodeJpegBytesToJ2c(snap.jpegBytes, maxDimension = maxDimension)?.bytes
    }

    /** Persist and apply the resident display name format preference immediately across the active session. */
    fun setDisplayNameFormat(format: app.linkpoint.core.model.DisplayNameFormat) {
        prefs.displayNameFormat = format
        session.setDisplayNameFormat(format)
    }

    /**
     * Sync a new account maturity rating with the connected grid and persist the confirmed
     * server value in [Prefs] for non-authoritative offline display.
     */
    suspend fun updateAccountMaturity(
        target: app.linkpoint.core.model.MaturityRating,
    ): Result<app.linkpoint.core.model.MaturityRating> = session.updateAccountMaturity(target).onSuccess { confirmed ->
        prefs.lastSyncedMaturityRating = confirmed.code
        lastSyncedMaturityRating.value = confirmed.code
    }

    /**
     * Raise the account's maturity rating to its server-permitted maximum and automatically
     * retry the blocked teleport once the simulator confirms the update.
     */
    fun raiseAccountMaturityAndRetryTeleport() {
        val state = session.accountMaturity.value
        val target = state.maxAllowed ?: return
        if (!state.canRaise) return
        scope.launch {
            val result = updateAccountMaturity(target)
            if (result.isSuccess) {
                session.retryTeleport()
            }
        }
    }

    /** Launch a teleport on [scope] so dismissing a modal (e.g. Picks / Classifieds) does not cancel it. */
    fun teleportToLocation(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 25f) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val target = regionName.trim()
        if (target.isEmpty()) return
        scope.launch {
            val _ = runCatching { session.teleport(target, x, y, z) }
        }
    }

    /** Launch a teleport to a saved recent location entry from the searchable dropdown. */
    fun teleportToHistoryLocation(entry: TeleportHistoryEntry) {
        if (session.state.value != ConnectionState.CONNECTED) return
        scope.launch {
            val _ = runCatching {
                if (!session.teleportToHistoryEntry(entry)) {
                    session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                }
            }
        }
    }

    /** Resolve [parcelId] via `ParcelInfoRequest` and teleport to it on [scope] when connected. */
    fun teleportToParcel(parcelId: UUID) {
        if (session.state.value != ConnectionState.CONNECTED) return
        scope.launch {
            try {
                val _ = session.teleportToParcel(parcelId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Session notices report teleport failures to the user.
            }
        }
    }

    /** Clear persisted recent teleport locations for the active grid. */
    fun clearRecentTeleportLocations() {
        prefs.clearRecentTeleportLocations(prefs.gridKey)
        recentTeleportLocations.value = emptyList()
    }

    /**
     * Clear persisted recent teleport locations for the active grid and return the captured
     * `(gridKey, snapshot)` pair so callers can restore them via [restoreRecentTeleportLocations].
     */
    fun clearRecentTeleportLocationsWithSnapshot(): Pair<String, List<TeleportHistoryEntry>> {
        val activeGrid = prefs.gridKey
        val snapshot = recentTeleportLocations.value.ifEmpty {
            prefs.loadRecentTeleportLocations(activeGrid)
        }
        prefs.clearRecentTeleportLocations(activeGrid)
        recentTeleportLocations.value = emptyList()
        return activeGrid to snapshot
    }

    /**
     * Restore a previously cleared teleport history [snapshot] for [gridKey], merging with any
     * newer teleports recorded in the meantime via [TeleportHistoryFilter.mergeRecent].
     * Updates [recentTeleportLocations] only when [gridKey] is still the active grid.
     */
    fun restoreRecentTeleportLocations(
        gridKey: String,
        snapshot: List<TeleportHistoryEntry>,
    ) {
        if (snapshot.isEmpty()) return
        val currentForGrid = if (prefs.gridKey == gridKey) {
            TeleportHistoryFilter.mergeRecent(
                incoming = recentTeleportLocations.value,
                existing = prefs.loadRecentTeleportLocations(gridKey),
            )
        } else {
            prefs.loadRecentTeleportLocations(gridKey)
        }
        val merged = TeleportHistoryFilter.mergeRecent(
            incoming = currentForGrid,
            existing = snapshot,
        )
        prefs.saveRecentTeleportLocations(gridKey, merged)
        if (prefs.gridKey == gridKey) {
            recentTeleportLocations.value = merged
        }
    }

    /** Switch to the Map tab and prefill [dest] so the resident can inspect or teleport from the map. */
    fun openLocationOnMap(dest: SlurlDestination) {
        pendingMapDestination.value = dest
        requestAppNavigation(tab = "MAP")
    }

    /** Route a decoded `ScriptTeleportRequest` (`Low 195`) event to the World Map without auto-teleporting. */
    fun handleScriptTeleportRequest(request: app.linkpoint.core.model.ScriptTeleportRequestEvent) {
        openLocationOnMap(request.toSlurlDestination())
    }

    /** Query [friendId]'s live global position (`FindAgent`) and switch to the Map tab. */
    fun locateFriendOnMap(friendId: UUID) {
        try {
            session.findFriendOnMap(friendId)
        } catch (_: IllegalStateException) {
            // Session disconnected while tapping Locate on Map; still switch to Map tab.
        }
        requestAppNavigation(tab = "MAP")
    }

    fun consumePendingMapDestination() {
        pendingMapDestination.value = null
    }

    /** Save an explicit SLurl destination into persisted recent teleport locations for quick access. */
    fun saveLandmarkDestination(dest: SlurlDestination) {
        val activeGrid = prefs.gridKey
        val entry = TeleportHistoryEntry(
            regionName = dest.region,
            regionHandle = 0L,
            x = dest.x.toFloat(),
            y = dest.y.toFloat(),
            z = dest.z.toFloat(),
            timestampMs = System.currentTimeMillis(),
        )
        val merged = TeleportHistoryFilter.mergeRecent(
            incoming = listOf(entry),
            existing = prefs.loadRecentTeleportLocations(activeGrid),
        )
        prefs.saveRecentTeleportLocations(activeGrid, merged)
        recentTeleportLocations.value = merged
    }

    /** Central URI router shared by external `ACTION_VIEW` intents and inline chat/notice links. */
    val uriRouter: ViewerUriRouter = ViewerUriRouter(
        object : ViewerUriRouteTarget {
            override val isConnected: Boolean
                get() = isViewerUriRouterConnected(session.state.value)

            override val customGrids: List<Grid>
                get() = this@ViewerHost.customGrids.value

            override fun onDisconnectedTeleport(destination: SlurlDestination, resolvedGridKey: String?) {
                retainedGrid = null
                if (resolvedGridKey != null) {
                    selectActiveGrid(resolvedGridKey)
                } else {
                    syncActiveGridSelection()
                }
                prefs.startLocation = destination.toStartLocationUri()
                pendingLoginDestination.value = destination
            }

            override fun onConfirmTeleport(destination: SlurlDestination) {
                pendingTeleportPrompt.value = destination
            }

            override fun onOpenWorldMap(destination: SlurlDestination) {
                openLocationOnMap(destination)
            }

            override fun onOpenProfile(agentId: UUID) {
                openProfile(agentId, session.knownName(agentId).orEmpty())
            }

            override fun onOpenIm(agentId: UUID) {
                val label = session.knownName(agentId)?.takeIf { it.isNotBlank() } ?: "Resident"
                imTarget.value = agentId to label
            }

            override fun onOpenGroupProfile(groupId: UUID) {
                openGroupInspector(groupId)
            }

            override fun onOpenGroupChat(groupId: UUID) {
                val label = session.groups.value.firstOrNull { it.id == groupId }?.name?.takeIf { it.isNotBlank() } ?: "Group"
                groupTarget.value = groupId to label
            }

            override fun onOpenParcelInfo(parcelId: UUID) {
                openParcelInspector(parcelId)
            }

            override fun onConfirmChatCommand(channel: Int, message: String) {
                pendingChatCommandPrompt.value = PendingChatCommand(channel = channel, message = message)
            }

            override fun onConfirmAgentAction(
                agentId: UUID,
                verb: app.linkpoint.core.tools.ViewerAgentVerb,
                sourceLabel: String?,
            ) {
                if (session.knownName(agentId).isNullOrBlank()) {
                    session.requestAvatarNames(listOf(agentId))
                }
                pendingAgentActionPrompt.value = PendingUriAgentAction(
                    agentId = agentId,
                    verb = verb,
                    sourceLabel = sourceLabel,
                )
            }

            override fun onOpenObjectIm(
                action: app.linkpoint.core.tools.ViewerUriAction.ObjectIm,
                sourceLabel: String?,
            ) {
                val ownerId = action.ownerId
                if (ownerId != null) {
                    if (action.groupOwned) {
                        session.requestGroupNamesForUi(listOf(ownerId))
                    } else if (session.knownName(ownerId).isNullOrBlank()) {
                        session.requestAvatarNames(listOf(ownerId))
                    }
                }
                pendingObjectImInfo.value = PendingObjectImInfo(
                    objectId = action.objectId,
                    name = action.name,
                    ownerId = action.ownerId,
                    slurl = action.slurl,
                    rawSlurl = action.rawSlurl,
                    groupOwned = action.groupOwned,
                    sourceLabel = sourceLabel,
                )
            }

            override fun onSelectInventoryItem(itemId: UUID) {
                requestInventoryReveal(itemId)
            }

            override fun onOpenExperienceProfile(experienceId: UUID) {
                openExperienceInspector(experienceId)
            }

            override fun onOpenClassified(classifiedId: UUID) {
                openClassifiedInspector(classifiedId)
            }

            override fun onOpenEvent(eventId: Long) {
                openEventInspector(eventId)
            }

            override fun onUnsupportedAppCommand(command: String) {
                pendingUnsupportedUriNotice.value = command
            }

            override fun onOpenWebUrlCaution(url: String, host: String, sourceLabel: String?) {
                val record = NotificationRecord(
                    id = "uri-web-${System.currentTimeMillis()}",
                    category = NotificationCategory.LINKS,
                    kind = NotificationKind.WEB_LINK,
                    title = "External Web Link",
                    subtitle = sourceLabel.orEmpty(),
                    body = "",
                    timestampMs = System.currentTimeMillis(),
                    requiresCaution = true,
                    modal = true,
                    url = url,
                    host = host,
                )
                openWebLinkCaution(record)
            }

            override fun onLocalRegionPairing(payload: app.linkpoint.core.tools.PairingPayload.LocalRegion) {
                pendingLocalRegionPairing.value = payload
            }

            override fun onRunRoutineTrigger(
                payload: app.linkpoint.core.tools.PairingPayload.RoutineTrigger,
                triggerSource: TriggerSource,
            ) {
                val cleanId = payload.routineId.trim()
                val matched = allRoutinesState.value.firstOrNull { it.id.equals(cleanId, ignoreCase = true) }
                pendingRoutineTrigger.value = PendingRoutineTrigger(
                    routineId = matched?.id ?: cleanId,
                    triggerSource = triggerSource,
                    routineName = matched?.name,
                    routineSummary = matched?.summary,
                    stepSummaries = matched?.steps?.map { it.label }.orEmpty(),
                    isBuiltIn = matched?.isBuiltIn == true,
                )
            }

            override fun onImportHopTour(payload: app.linkpoint.core.tools.PairingPayload.HopTour) {
                val result = hopItineraryController.importTourWithResult(payload.tour)
                if (!result.stagedForNextLogin) {
                    hopItineraryController.startItinerary(result.itinerary.id)
                    openPlacesDrawer(PlacesTab.ITINERARIES)
                }
            }

            override fun onImportSpatialPins(
                action: ViewerUriAction.SpatialPinPack,
                sourceLabel: String?,
            ) {
                pendingSpatialPinImport.value = PendingSpatialPinImport(
                    pins = action.pins,
                    packTitle = action.packTitle,
                    sourceLabel = sourceLabel,
                )
            }

            override fun onOpenResidentPass(payload: app.linkpoint.core.tools.PairingPayload.ResidentPass) {
                val label = payload.displayName?.takeIf { it.isNotBlank() }
                    ?: session.knownName(payload.agentId).orEmpty()
                openProfile(payload.agentId, label)
            }

            override fun onOpenGroupInvite(payload: app.linkpoint.core.tools.PairingPayload.GroupInvite) {
                openGroupInspector(payload.groupId)
            }

            override fun onOpenPaymentRequest(payload: app.linkpoint.core.tools.PairingPayload.PaymentRequest) {
                val label = session.knownName(payload.recipientId).orEmpty()
                openPaymentModal(
                    PaymentTarget.Resident(
                        id = payload.recipientId,
                        name = label,
                        prefilledAmountLinden = payload.amountLinden,
                        prefilledMemo = payload.memo,
                        requiresResolvedName = true,
                    ),
                )
            }

            override fun onDisconnectedPassOrPayment(payload: app.linkpoint.core.tools.PairingPayload) {
                pendingDisconnectedPassPayload.value = payload
            }

            override fun onRecordBreadcrumb(category: String, message: String) {
                bugReporter.recordBreadcrumb(category, message)
            }
        },
    )

    /**
     * Handles an external `ACTION_VIEW` deep link (`secondlife://`, `sl://`, `hop://`,
     * `maps.secondlife.com/secondlife/`, or `secondlife:///app/...`).
     */
    fun handleExternalSlurl(rawUri: String): Boolean = uriRouter.route(rawUri, sourceLabel = null)

    /**
     * Handles an incoming `ACTION_NDEF_DISCOVERED` NFC intent containing a `PairingPayloadCodec`
     * URI record (`linkpoint://pair/...` or SLURL) via [ViewerUriRouter].
     */
    fun handleNdefIntent(intent: Intent): Boolean = uriRouter.routeNdefIntent(intent, sourceLabel = null)

    fun dismissLocalRegionPairing() {
        pendingLocalRegionPairing.value = null
    }

    fun dismissPendingDisconnectedPassPayload() {
        pendingDisconnectedPassPayload.value = null
    }

    /**
     * Routes a decoded [app.linkpoint.core.tools.PairingPayload] from an in-app QR scanner
     * through [uriRouter], preserving all confirmation and spend guardrails.
     */
    fun handleScannedPairingPayload(payload: PairingPayload): Boolean {
        val rawUri = when (payload) {
            is PairingPayload.Slurl -> payload.rawUrl

            is PairingPayload.LocalRegion ->
                PairingPayloadCodec.encodeLocalRegion(
                    loginUrl = payload.loginUrl,
                    inviteCode = payload.inviteCode,
                    label = payload.label,
                    tlsFingerprintSha256 = payload.tlsFingerprintSha256,
                )

            is PairingPayload.McpClient -> null

            is PairingPayload.RoutineTrigger ->
                PairingPayloadCodec.encodeRoutineTrigger(payload.routineId)

            is PairingPayload.HopTour -> payload.rawPayload

            is PairingPayload.ResidentPass ->
                PairingPayloadCodec.encodeResidentPass(
                    agentId = payload.agentId,
                    displayName = payload.displayName,
                )

            is PairingPayload.GroupInvite ->
                PairingPayloadCodec.encodeGroupInvite(
                    groupId = payload.groupId,
                    groupName = payload.groupName,
                )

            is PairingPayload.PaymentRequest ->
                PairingPayloadCodec.encodePaymentRequest(
                    recipientId = payload.recipientId,
                    amountLinden = payload.amountLinden,
                    recipientName = payload.recipientName,
                    memo = payload.memo,
                )
        } ?: return false
        return uriRouter.route(
            rawUri = rawUri,
            sourceLabel = "QR",
            triggerSource = TriggerSource.Qr(),
        )
    }

    /**
     * Routes a teleport SLURL (and optional attached [app.linkpoint.viewer.calendar.EventReadyKit])
     * originating from a scheduled event reminder. If [reminderGridScope] is non-blank and does not
     * match the active grid scope, queues an explicit cross-grid confirmation prompt before
     * running any outfit, look preset, teleport, or invite actions.
     */
    fun handleReminderSlurl(
        rawUri: String,
        reminderGridScope: String,
        reminderId: String? = null,
    ): Boolean {
        val trimmedUri = rawUri.trim()
        val cleanReminderId = reminderId?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedUri.isEmpty() && cleanReminderId == null) return false
        val persistedReminder = cleanReminderId?.let { id ->
            EventReminderStore.findById(app, id)
        }
        val effectiveScope = reminderGridScope.trim().ifEmpty {
            persistedReminder?.gridScope.orEmpty().trim()
        }
        val normalizedReminderScope = effectiveScope.takeIf { it.isNotEmpty() }?.let(prefs::resolveGridScope).orEmpty()
        val currentScope = prefs.resolveGridScope(activeGridCacheKey.value)
        if (normalizedReminderScope.isNotEmpty() && !normalizedReminderScope.equals(currentScope, ignoreCase = true)) {
            pendingCrossGridReminderTeleport.value = CrossGridReminderTeleportPrompt(
                slurl = trimmedUri.ifEmpty { persistedReminder?.slurl.orEmpty() },
                reminderGridScope = normalizedReminderScope,
                activeGridScope = currentScope,
                reminderId = cleanReminderId,
            )
            return true
        }
        return dispatchReminderAction(
            slurl = trimmedUri.ifEmpty { persistedReminder?.slurl.orEmpty() },
            reminder = persistedReminder,
            expectedGridScopeOverride = normalizedReminderScope.ifEmpty { null },
        )
    }

    fun confirmCrossGridReminderTeleport() {
        val prompt = pendingCrossGridReminderTeleport.value ?: return
        pendingCrossGridReminderTeleport.value = null
        val persistedReminder = prompt.reminderId?.let { id ->
            EventReminderStore.findById(app, id)
        }
        val _ = dispatchReminderAction(
            slurl = prompt.slurl,
            reminder = persistedReminder,
            expectedGridScopeOverride = prompt.activeGridScope,
        )
    }

    private fun dispatchReminderAction(
        slurl: String,
        reminder: ScheduledEventReminder?,
        expectedGridScopeOverride: String? = null,
    ): Boolean {
        if (reminder != null && reminder.hasReadyKit) {
            val _ = eventReadyKitCoordinator.launch(
                reminder = reminder,
                slurlOverride = slurl.takeIf { it.isNotBlank() },
                expectedGridScope = expectedGridScopeOverride,
            )
            return true
        }
        if (slurl.isBlank()) return false
        return handleExternalSlurl(slurl)
    }

    fun dismissCrossGridReminderTeleport() {
        pendingCrossGridReminderTeleport.value = null
    }

    fun cleanupStagedPendingUpload(upload: PendingInboundUpload?) {
        when (upload) {
            is PendingInboundUpload.StagedImage -> {
                val _ = runCatching { java.io.File(upload.filePath).delete() }
            }

            is PendingInboundUpload.StagedImageBatch -> {
                val _ = InboundShareStager.deleteBatchDirectory(upload.batchDirPath)
            }

            else -> Unit
        }
    }

    /** Routes a staged inbound `ACTION_SEND` image to `AssetUploadScreen` (or queues until login). */
    fun handleInboundSharedImage(
        filePath: String,
        displayName: String,
        sourceAppLabel: String? = null,
    ) {
        bugReporter.recordBreadcrumb("share", "Inbound shared image queued: $displayName")
        cleanupStagedPendingUpload(pendingInboundUpload.value)
        pendingInboundUpload.value =
            PendingInboundUpload.StagedImage(
                filePath = filePath,
                displayName = displayName,
                sourceAppLabel = sourceAppLabel,
            )
        if (session.state.value == ConnectionState.CONNECTED) {
            requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }
    }

    /** Routes a staged inbound `ACTION_SEND_MULTIPLE` image batch to `AssetUploadScreen` (or queues until login). */
    fun handleInboundSharedImageBatch(
        batchDirPath: String,
        items: List<PendingInboundUpload.StagedImageItem>,
        sourceAppLabel: String? = null,
    ) {
        if (items.isEmpty()) return
        bugReporter.recordBreadcrumb("share", "Inbound shared image batch queued: ${items.size} items")
        cleanupStagedPendingUpload(pendingInboundUpload.value)
        pendingInboundUpload.value =
            PendingInboundUpload.StagedImageBatch(
                batchDirPath = batchDirPath,
                items = items,
                sourceAppLabel = sourceAppLabel,
            )
        if (session.state.value == ConnectionState.CONNECTED) {
            requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }
    }

    fun resolveLocalTextureData(localTextureId: UUID): TextureData? = localTextureController.resolveLocalTextureData(localTextureId)

    fun resolveLocalTextureEntry(localTextureId: UUID): LocalTextureEntry? = localTextureController.resolveLocalTextureEntry(localTextureId)

    fun readLocalTexturePngBytes(localTextureId: UUID): ByteArray? = localTextureController.readLocalTexturePngBytes(localTextureId)

    fun promoteLocalTextureToUpload(localTextureId: UUID): Boolean = localTextureController.promoteLocalTextureToUpload(localTextureId)

    fun completeLocalTexturePromotion(localTextureId: UUID, serverAssetId: UUID): PromotionDispatchStatus = localTextureController.completeLocalTexturePromotion(localTextureId, serverAssetId)

    fun promoteLocalPbrMaterialToUpload(localMaterialId: UUID): Boolean = localTextureController.promoteLocalPbrMaterialToUpload(localMaterialId)

    fun completeLocalPbrMaterialPromotion(localMaterialId: UUID, serverMaterialAssetId: UUID): List<app.linkpoint.core.image.LocalPbrFacePromotion> = localTextureController.completeLocalPbrMaterialPromotion(localMaterialId, serverMaterialAssetId)

    fun hotReloadLocalTexture(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
    ): LocalTextureEntry? = localTextureController.hotReloadLocalTexture(
        localTextureId = localTextureId,
        width = width,
        height = height,
        rgbaBottomUp = rgbaBottomUp,
        hasAlpha = hasAlpha,
        pngBytes = pngBytes,
    )

    fun applyLocalBomOverride(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean = localTextureController.applyLocalBomOverride(bakedSlot, localTextureId)

    fun clearLocalBomOverride(bakedSlot: Int): Boolean = localTextureController.clearLocalBomOverride(bakedSlot)

    fun removeLocalPbrMaterial(localMaterialId: UUID) = localTextureController.removeLocalPbrMaterial(localMaterialId)

    fun removeLocalTexture(localTextureId: UUID) = localTextureController.removeLocalTexture(localTextureId)

    fun evictLocalTextureIds(ids: Collection<UUID>) = localTextureController.evictLocalTextureIds(ids)

    fun clearSessionLocalTextureBindings() = localTextureController.clearSessionLocalTextureBindings()

    fun clearAllLocalTextures() = localTextureController.clearAllLocalTextures()

    /**
     * Queues non-SLURL inbound `ACTION_SEND` plain text for the in-app destination sheet
     * (or holds it until sign-in when disconnected).
     */
    fun handleInboundSharedText(
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        bugReporter.recordBreadcrumb("share", "Inbound shared text queued for destination sheet")
        pendingInboundTextShare.value =
            PendingInboundTextShare(
                text = clean,
                subject = subject,
                sourceAppLabel = sourceAppLabel,
                directShareTarget = null,
            )
    }

    /**
     * Routes Direct Share plain text directly into the target IM or Group Chat composer via
     * [ChatDraftStore] (pre-filling without auto-sending), or queues until sign-in.
     */
    fun handleDirectShareText(
        target: DirectShareTarget,
        text: String,
        subject: String? = null,
        sourceAppLabel: String? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        bugReporter.recordBreadcrumb("share", "Direct Share text routed to $target")
        if (session.state.value == ConnectionState.CONNECTED) {
            applyDirectShareText(target = target, text = clean)
        } else {
            pendingInboundTextShare.value =
                PendingInboundTextShare(
                    text = clean,
                    subject = subject,
                    sourceAppLabel = sourceAppLabel,
                    directShareTarget = target,
                )
        }
    }

    private fun applyDirectShareText(
        target: DirectShareTarget,
        text: String,
    ) {
        when (target) {
            is DirectShareTarget.PrivateIm -> {
                val label = session.knownName(target.peerId)?.takeIf { it.isNotBlank() } ?: "Resident"
                chatDrafts.setDraft(ChatDraftKey.Im(target.peerId), text)
                imTarget.value = target.peerId to label
                requestAppNavigation(tab = "CHAT")
            }

            is DirectShareTarget.GroupChat -> {
                val label = session.groups.value.firstOrNull { it.id == target.groupId }?.name?.takeIf { it.isNotBlank() }
                    ?: "Group"
                chatDrafts.setDraft(ChatDraftKey.Group(target.groupId), text)
                groupTarget.value = target.groupId to label
                requestAppNavigation(tab = "CHAT")
            }
        }
    }

    fun routePendingShareToLocalChat() {
        val share = pendingInboundTextShare.value ?: return
        pendingInboundTextShare.value = null
        chatDrafts.setDraft(ChatDraftKey.Local, share.text)
        chatTabTarget.value = (++chatNavSeq) to 0
        requestAppNavigation(tab = "CHAT")
    }

    fun routePendingShareToIm(
        peerId: UUID,
        displayName: String,
    ) {
        val share = pendingInboundTextShare.value ?: return
        pendingInboundTextShare.value = null
        chatDrafts.setDraft(ChatDraftKey.Im(peerId), share.text)
        imTarget.value = peerId to displayName
        requestAppNavigation(tab = "CHAT")
    }

    fun routePendingShareToGroup(
        groupId: UUID,
        groupName: String,
    ) {
        val share = pendingInboundTextShare.value ?: return
        pendingInboundTextShare.value = null
        chatDrafts.setDraft(ChatDraftKey.Group(groupId), share.text)
        groupTarget.value = groupId to groupName
        requestAppNavigation(tab = "CHAT")
    }

    fun routePendingShareToNotecard() {
        val share = pendingInboundTextShare.value ?: return
        pendingInboundTextShare.value = null
        cleanupStagedPendingUpload(pendingInboundUpload.value)
        pendingInboundUpload.value =
            PendingInboundUpload.SharedText(
                text = share.text,
                subject = share.subject,
            )
        if (session.state.value == ConnectionState.CONNECTED) {
            requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }
    }

    fun dismissPendingInboundTextShare() {
        pendingInboundTextShare.value = null
    }

    /** Handles static and dynamic Android launcher shortcut intents with safe disconnected queuing. */
    fun handleLauncherShortcut(action: LauncherShortcutAction) {
        when (action) {
            LauncherShortcutAction.TeleportHome -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Home")
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.teleportHome()
                    requestAppNavigation(tab = "WORLD")
                } else {
                    prefs.startLocation = "home"
                    pendingShortcutAction.value = PendingShortcutAction.TeleportHome
                }
            }

            LauncherShortcutAction.UploadTexture -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Upload Texture")
                pendingInboundUpload.value = PendingInboundUpload.OpenTextureMode
                if (session.state.value == ConnectionState.CONNECTED) {
                    requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
                }
            }

            is LauncherShortcutAction.SwitchAccount -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Switch Account (${action.gridKey})")
                val matched =
                    savedAccounts.value.firstOrNull { profile ->
                        profile.gridKey.equals(action.gridKey, ignoreCase = true) &&
                            profile.residentName.equals(action.residentName, ignoreCase = true)
                    }
                if (matched != null) {
                    switchToSavedAccount(matched)
                }
            }

            is LauncherShortcutAction.TeleportLandmark -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Landmark (${action.landmarkName})")
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.teleportToLandmark(action.assetId, action.landmarkName)
                    requestAppNavigation(tab = "WORLD")
                } else {
                    pendingShortcutAction.value =
                        PendingShortcutAction.TeleportLandmark(
                            assetId = action.assetId,
                            landmarkName = action.landmarkName,
                        )
                }
            }

            is LauncherShortcutAction.TeleportLocation -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Teleport Location (${action.landmarkName})")
                if (session.state.value == ConnectionState.CONNECTED) {
                    scope.launch {
                        session.teleport(
                            regionName = action.regionName,
                            x = action.x.toFloat(),
                            y = action.y.toFloat(),
                            z = action.z.toFloat(),
                        )
                    }
                    requestAppNavigation(tab = "WORLD")
                } else {
                    runCatching {
                        CachedFavoriteLandmark(
                            name = action.landmarkName,
                            regionName = action.regionName,
                            x = action.x,
                            y = action.y,
                            z = action.z,
                        ).toStartLocationUri()
                    }.getOrNull()?.let { uri ->
                        prefs.startLocation = uri
                    }
                    pendingShortcutAction.value =
                        PendingShortcutAction.TeleportLocation(
                            regionName = action.regionName,
                            x = action.x,
                            y = action.y,
                            z = action.z,
                            landmarkName = action.landmarkName,
                        )
                }
            }

            is LauncherShortcutAction.EquipOutfit -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Equip Outfit (${action.outfitName})")
                if (session.state.value == ConnectionState.CONNECTED) {
                    val _ = shortcutOutfitEquipCoordinator.launchEquip(
                        folderId = action.folderId,
                        awaitWearablesSync = false,
                    )
                    requestAppNavigation(tab = "WORLD")
                } else {
                    shortcutOutfitEquipCoordinator.cancelPending()
                    pendingShortcutAction.value =
                        PendingShortcutAction.EquipOutfit(
                            folderId = action.folderId,
                            outfitName = action.outfitName,
                        )
                }
            }

            is LauncherShortcutAction.OpenFriendIm -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Open Friend IM (${action.friendName})")
                if (session.state.value == ConnectionState.CONNECTED) {
                    val label = action.friendName.ifBlank { session.knownName(action.agentId) ?: "Resident" }
                    imTarget.value = action.agentId to label
                    requestAppNavigation(tab = "CHAT")
                } else {
                    pendingShortcutAction.value =
                        PendingShortcutAction.OpenFriendIm(
                            agentId = action.agentId,
                            friendName = action.friendName,
                        )
                }
            }

            is LauncherShortcutAction.OpenFriendProfile -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Open Friend Profile (${action.friendName})")
                if (session.state.value == ConnectionState.CONNECTED) {
                    openProfile(action.agentId, action.friendName)
                } else {
                    pendingShortcutAction.value =
                        PendingShortcutAction.OpenFriendProfile(
                            agentId = action.agentId,
                            friendName = action.friendName,
                        )
                }
            }

            is LauncherShortcutAction.RunRoutine -> {
                bugReporter.recordBreadcrumb("shortcut", "Launcher shortcut: Run Routine (${action.routineId})")
                val _ = runRoutineFromTrigger(action.routineId, triggerSource = "Launcher Shortcut")
            }
        }
    }

    fun consumePendingInboundUpload(): PendingInboundUpload? {
        val current = pendingInboundUpload.value
        if (current != null) {
            pendingInboundUpload.value = null
        }
        return current
    }

    fun dismissPendingInboundActions() {
        cleanupStagedPendingUpload(pendingInboundUpload.value)
        pendingInboundUpload.value = null
        pendingInboundTextShare.value = null
        pendingShortcutAction.value = null
        shortcutOutfitEquipCoordinator.cancelPending()
        eventReadyKitCoordinator.cancelAll()
    }

    private fun flushPendingInboundActionsOnConnect() {
        val pendingText = pendingInboundTextShare.value
        val directTarget = pendingText?.directShareTarget
        if (pendingText != null && directTarget != null) {
            pendingInboundTextShare.value = null
            applyDirectShareText(target = directTarget, text = pendingText.text)
        }
        val pendingPass = pendingDisconnectedPassPayload.value
        if (pendingPass != null) {
            pendingDisconnectedPassPayload.value = null
            val _ = handleScannedPairingPayload(pendingPass)
        }
        if (pendingInboundUpload.value != null) {
            requestAppNavigation(tab = "MORE", moreScreen = "ASSET_UPLOAD")
        }
        val _ = eventReadyKitCoordinator.onConnected()
        val shortcut = pendingShortcutAction.value ?: return
        pendingShortcutAction.value = null
        when (shortcut) {
            PendingShortcutAction.TeleportHome -> {
                // Login startLocation was already set to "home" when queued disconnected.
                requestAppNavigation(tab = "WORLD")
            }

            is PendingShortcutAction.TeleportLandmark -> {
                session.teleportToLandmark(shortcut.assetId, shortcut.landmarkName)
                requestAppNavigation(tab = "WORLD")
            }

            is PendingShortcutAction.TeleportLocation -> {
                scope.launch {
                    session.teleport(
                        regionName = shortcut.regionName,
                        x = shortcut.x.toFloat(),
                        y = shortcut.y.toFloat(),
                        z = shortcut.z.toFloat(),
                    )
                }
                requestAppNavigation(tab = "WORLD")
            }

            is PendingShortcutAction.EquipOutfit -> {
                requestAppNavigation(tab = "WORLD")
                val _ = shortcutOutfitEquipCoordinator.launchEquip(
                    folderId = shortcut.folderId,
                    awaitWearablesSync = true,
                )
            }

            is PendingShortcutAction.OpenFriendIm -> {
                val label = shortcut.friendName.ifBlank { session.knownName(shortcut.agentId) ?: "Resident" }
                imTarget.value = shortcut.agentId to label
                requestAppNavigation(tab = "CHAT")
            }

            is PendingShortcutAction.OpenFriendProfile -> {
                openProfile(shortcut.agentId, shortcut.friendName)
            }
        }
    }

    /**
     * Returns `true` when the session is actively reconnecting (transient UDP circuit recovery or
     * auto-reconnect handover) so outbound text chat and IMs should be queued instead of rejected.
     */
    fun canQueueOutboundChat(): Boolean {
        val state = session.state.value
        if (state == ConnectionState.RECONNECTING || state == ConnectionState.CONNECTING) return true
        return state != ConnectionState.CONNECTED &&
            state != ConnectionState.LOGGING_OUT &&
            isAutoReconnectActive()
    }

    fun activeChatSessionGridKey(): String? = OutboundChatQueue.normalizeGridKey(
        activeSessionGridKey.takeIf { it.isNotBlank() } ?: retainedGrid?.key ?: prefs.gridKey,
    )

    fun activeChatSessionAccountId(): UUID? = session.selfId ?: session.retainedReconnectAgentId.takeIf { canQueueOutboundChat() }

    fun activeDirectReplySessionScope(): ChatSessionScope? {
        val state = session.state.value
        val sessionLiveOrReconnecting = state == ConnectionState.CONNECTED || canQueueOutboundChat()
        if (!sessionLiveOrReconnecting) return null
        return ChatSessionScope.ofOrNull(
            gridKey = activeChatSessionGridKey(),
            accountId = activeChatSessionAccountId(),
        )
    }

    internal fun liveBuildStudioSwatches(): BuildStudioMaterialSwatchSession = liveBuildStudioSwatchRegistry.bind(
        activeDirectReplySessionScope().takeIf {
            session.state.value == ConnectionState.CONNECTED && session.selfId != null
        },
    )

    /** Enqueues a 1:1 IM into [outboundChatQueue] while reconnecting. */
    fun enqueuePrivateIm(
        peerId: UUID,
        text: String,
        peerName: String? = null,
        sessionId: UUID? = null,
    ): QueuedChatMessage? {
        val gridKey = activeChatSessionGridKey() ?: return null
        val accountId = activeChatSessionAccountId() ?: return null
        return outboundChatQueue.enqueue(
            target = OutboundChatTarget.PrivateIm(
                peerId = peerId,
                peerName = peerName?.takeIf { it.isNotBlank() },
                sessionId = sessionId,
            ),
            text = text,
            gridKey = gridKey,
            accountId = accountId,
        )
    }

    /** Enqueues a group chat message into [outboundChatQueue] while reconnecting. */
    fun enqueueGroupChat(
        groupId: UUID,
        text: String,
        groupName: String? = null,
    ): QueuedChatMessage? {
        val gridKey = activeChatSessionGridKey() ?: return null
        val accountId = activeChatSessionAccountId() ?: return null
        return outboundChatQueue.enqueue(
            target = OutboundChatTarget.GroupChat(
                groupId = groupId,
                groupName = groupName?.takeIf { it.isNotBlank() },
            ),
            text = text,
            gridKey = gridKey,
            accountId = accountId,
        )
    }

    /** Enqueues an ad-hoc conference chat message into [outboundChatQueue] while reconnecting. */
    fun enqueueConferenceChat(
        sessionId: UUID,
        text: String,
        conferenceTitle: String? = null,
    ): QueuedChatMessage? {
        val gridKey = activeChatSessionGridKey() ?: return null
        val accountId = activeChatSessionAccountId() ?: return null
        return outboundChatQueue.enqueue(
            target = OutboundChatTarget.ConferenceChat(
                sessionId = sessionId,
                conferenceTitle = conferenceTitle?.takeIf { it.isNotBlank() },
            ),
            text = text,
            gridKey = gridKey,
            accountId = accountId,
        )
    }

    /** Enqueues a local chat message tagged with the current/last-known region name. */
    fun enqueueLocalChat(
        text: String,
        chatType: Int = 1,
        channel: Int = 0,
    ): QueuedChatMessage? {
        val gridKey = activeChatSessionGridKey() ?: return null
        val accountId = activeChatSessionAccountId() ?: return null
        return outboundChatQueue.enqueue(
            target = OutboundChatTarget.LocalChat(
                chatType = chatType,
                channel = channel,
                regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName,
            ),
            text = text,
            gridKey = gridKey,
            accountId = accountId,
        )
    }

    /** Cancels a pending or failed queued chat message by [clientId] before delivery. */
    fun cancelQueuedChatMessage(clientId: String): Boolean {
        val removed = outboundChatQueue.cancel(clientId)
        if (removed) {
            backgroundNotifications.onQueuedDirectReplyCancelled(clientId)
        }
        return removed
    }

    /** Prunes expired queued messages and alerts the user for any expired inline direct replies. */
    fun pruneExpiredOutboundChat(): List<QueuedChatMessage> {
        val expired = outboundChatQueue.pruneExpired()
        if (expired.isNotEmpty()) {
            backgroundNotifications.onQueuedDirectRepliesExpired(expired.map { it.clientId })
        }
        return expired
    }

    /** Flushes queued outbound chat and IM messages once in strict FIFO order on reconnect. */
    fun flushOutboundChatQueueOnConnect(): OutboundChatFlushReport {
        // Callers trigger from flow collectors, whose emissions can be stale by
        // the time they run (a disconnect/reconnect raced ahead of them). A
        // flush that is no longer on a connected session must defer, never
        // discard: teardown has already cleared the session identity the
        // queue scope check needs, and the next CONNECTED flush re-triggers.
        if (session.state.value != ConnectionState.CONNECTED) {
            return OutboundChatFlushReport(
                deferredCount = outboundChatQueue.pendingMessages.value.count {
                    it.status == QueuedChatStatus.PENDING
                },
            )
        }
        val currentRegionName = session.region.value?.name?.takeIf { it.isNotBlank() }
        val currentGridKey = activeChatSessionGridKey()
        val currentAccountId = session.selfId
        val report = outboundChatQueue.flush(
            currentRegionName = currentRegionName,
            currentGridKey = currentGridKey,
            currentAccountId = currentAccountId,
            isStillConnected = { session.state.value == ConnectionState.CONNECTED },
            isItemReady = { queued ->
                when (val target = queued.target) {
                    is OutboundChatTarget.GroupChat -> {
                        if (!session.capabilitiesSettled.value) {
                            false
                        } else if (session.isGroupSessionReady(target.groupId)) {
                            true
                        } else {
                            try {
                                session.startGroupSession(target.groupId)
                                session.isGroupSessionReady(target.groupId)
                            } catch (_: IllegalStateException) {
                                false
                            }
                        }
                    }

                    is OutboundChatTarget.LocalChat -> target.regionName.isNullOrBlank() || currentRegionName != null

                    is OutboundChatTarget.PrivateIm,
                    is OutboundChatTarget.ConferenceChat,
                    -> true
                }
            },
        ) { queued ->
            when (val target = queued.target) {
                is OutboundChatTarget.PrivateIm -> {
                    session.sendInstantMessage(
                        toId = target.peerId,
                        text = queued.text,
                        peerName = target.peerName,
                    )
                }

                is OutboundChatTarget.GroupChat -> {
                    session.sendGroupChat(
                        groupId = target.groupId,
                        text = queued.text,
                    )
                }

                is OutboundChatTarget.ConferenceChat -> {
                    if (target.sessionId !in session.conferenceSessions.value) {
                        throw NoSuchElementException("Conference session ${target.sessionId} is no longer active")
                    }
                    session.sendConferenceChat(
                        conferenceSessionId = target.sessionId,
                        text = queued.text,
                    )
                }

                is OutboundChatTarget.LocalChat -> {
                    session.sendChat(
                        text = queued.text,
                        chatType = target.chatType,
                        channel = target.channel,
                    )
                }
            }
        }
        backgroundNotifications.onOutboundChatFlushed(report)
        return report
    }

    /** Routes an inline URI tapped in chat, the mini-feed, or a group notice through [uriRouter]. */
    fun handleViewerUri(rawUri: String, sourceLabel: String? = null): Boolean = uriRouter.route(rawUri, sourceLabel = sourceLabel)

    fun <T, S> launchUriInspectorLoad(
        priorJob: Job?,
        stateFlow: MutableStateFlow<S?>,
        loadingState: S,
        @StringRes fallbackErrorResId: Int,
        logTag: String,
        load: suspend () -> T?,
        onLoaded: (T) -> S,
        onError: (String) -> S,
    ): Job {
        priorJob?.cancel()
        stateFlow.value = loadingState
        return scope.launch {
            val result = runCatching { load() }
            val failure = result.exceptionOrNull()
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            val loaded = result.getOrNull()
            stateFlow.value = if (loaded != null) {
                onLoaded(loaded)
            } else {
                val localizedContext = resolveLocalizedContext(
                    languageTag = appLanguageTag.value,
                    forceTarget = false,
                )
                val fallbackMessage = localizedContext.getString(fallbackErrorResId)
                val message = (failure as? Exception)?.let { ex ->
                    ViewerHostBridge.formatExceptionUserFacing(
                        context = localizedContext,
                        error = ex,
                        fallbackMessage = fallbackMessage,
                    )
                } ?: fallbackMessage
                onError(message)
            }
        }
    }

    fun openGroupInspector(groupId: UUID) {
        groupInspectorJob = launchUriInspectorLoad(
            priorJob = groupInspectorJob,
            stateFlow = groupInspectorState,
            loadingState = UriGroupInspectorState.Loading(groupId),
            fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_GROUP_INSPECTOR_UNAVAILABLE),
            logTag = "UriGroupInspector",
            load = { session.requestGroupProfileAsync(groupId) },
            onLoaded = { profile -> UriGroupInspectorState.Loaded(profile) },
            onError = { message ->
                UriGroupInspectorState.Error(
                    groupId = groupId,
                    message = message,
                )
            },
        )
    }

    fun dismissGroupInspector() {
        groupInspectorJob?.cancel()
        groupInspectorState.value = null
    }

    fun openParcelInspector(parcelId: UUID) {
        parcelInspectorJob = launchUriInspectorLoad(
            priorJob = parcelInspectorJob,
            stateFlow = parcelInspectorState,
            loadingState = UriParcelInspectorState.Loading(parcelId),
            fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_PARCEL_INSPECTOR_UNAVAILABLE),
            logTag = "UriParcelInspector",
            load = { session.requestParcelInfo(parcelId) },
            onLoaded = { info -> UriParcelInspectorState.Loaded(info) },
            onError = { message ->
                UriParcelInspectorState.Error(
                    parcelId = parcelId,
                    message = message,
                )
            },
        )
    }

    fun dismissParcelInspector() {
        parcelInspectorJob?.cancel()
        parcelInspectorState.value = null
    }

    fun dismissPendingChatCommand() {
        pendingChatCommandPrompt.value = null
    }

    fun confirmPendingChatCommand() {
        val pending = pendingChatCommandPrompt.value ?: return
        pendingChatCommandPrompt.value = null
        session.sendChat(pending.message, chatType = 1, channel = pending.channel)
    }

    fun dismissPendingAgentAction() {
        pendingAgentActionPrompt.value = null
    }

    fun confirmPendingAgentAction() {
        val pending = pendingAgentActionPrompt.value ?: return
        pendingAgentActionPrompt.value = null
        val resolvedName = session.avatarNames.value[pending.agentId]?.format(session.displayNameFormat.value)
            ?.takeIf { it.isNotBlank() }
            ?: session.knownName(pending.agentId)?.takeIf { it.isNotBlank() }
            ?: "Resident"
        when (pending.verb) {
            ViewerAgentVerb.PAY -> {
                openPaymentModal(PaymentTarget.Resident(id = pending.agentId, name = resolvedName))
            }

            ViewerAgentVerb.OFFER_TELEPORT -> {
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.offerTeleport(pending.agentId)
                }
            }

            ViewerAgentVerb.REQUEST_FRIEND -> {
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.sendFriendRequest(pending.agentId)
                }
            }

            ViewerAgentVerb.REMOVE_FRIEND -> {
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.removeFriend(pending.agentId)
                }
            }

            ViewerAgentVerb.MUTE -> {
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.muteEntity(id = pending.agentId, name = resolvedName)
                }
            }

            ViewerAgentVerb.UNMUTE -> {
                if (session.state.value == ConnectionState.CONNECTED) {
                    session.unmuteEntity(id = pending.agentId, name = resolvedName)
                }
            }

            else -> Unit
        }
    }

    fun dismissPendingObjectImInfo() {
        pendingObjectImInfo.value = null
    }

    fun openExperienceInspector(experienceId: UUID) {
        experienceInspectorJob = launchUriInspectorLoad(
            priorJob = experienceInspectorJob,
            stateFlow = experienceInspectorState,
            loadingState = UriExperienceInspectorState.Loading(experienceId),
            fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_EXPERIENCE_INSPECTOR_UNAVAILABLE),
            logTag = "UriExperienceInspector",
            load = { session.requestExperienceSummary(experienceId) },
            onLoaded = { summary -> UriExperienceInspectorState.Loaded(summary) },
            onError = { message ->
                UriExperienceInspectorState.Error(
                    experienceId = experienceId,
                    message = message,
                )
            },
        )
    }

    fun dismissExperienceInspector() {
        experienceInspectorJob?.cancel()
        experienceInspectorState.value = null
    }

    fun openClassifiedInspector(classifiedId: UUID) {
        classifiedInspectorJob = launchUriInspectorLoad(
            priorJob = classifiedInspectorJob,
            stateFlow = classifiedInspectorState,
            loadingState = UriClassifiedInspectorState.Loading(classifiedId),
            fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_CLASSIFIED_INSPECTOR_UNAVAILABLE),
            logTag = "UriClassifiedInspector",
            load = { session.requestClassifiedDetail(classifiedId) },
            onLoaded = { detail -> UriClassifiedInspectorState.Loaded(detail) },
            onError = { message ->
                UriClassifiedInspectorState.Error(
                    classifiedId = classifiedId,
                    message = message,
                )
            },
        )
    }

    fun dismissClassifiedInspector() {
        classifiedInspectorJob?.cancel()
        classifiedInspectorState.value = null
    }

    fun openEventInspector(eventId: Long) {
        eventInspectorJob = launchUriInspectorLoad(
            priorJob = eventInspectorJob,
            stateFlow = eventInspectorState,
            loadingState = UriEventInspectorState.Loading(eventId),
            fallbackErrorResId = ViewerHostBridge.stringRes(ViewerHostStringKey.URI_EVENT_INSPECTOR_UNAVAILABLE),
            logTag = "UriEventInspector",
            load = { session.requestEventInfo(eventId) },
            onLoaded = { info -> UriEventInspectorState.Loaded(info) },
            onError = { message ->
                UriEventInspectorState.Error(
                    eventId = eventId,
                    message = message,
                )
            },
        )
    }

    fun dismissEventInspector() {
        eventInspectorJob?.cancel()
        eventInspectorState.value = null
    }

    fun consumeUnsupportedUriNotice() {
        pendingUnsupportedUriNotice.value = null
    }

    fun dismissPendingRoutineTrigger() {
        pendingRoutineTrigger.value = null
    }

    fun confirmPendingRoutineTrigger() {
        val pending = pendingRoutineTrigger.value ?: return
        pendingRoutineTrigger.value = null
        val localizedContext = resolveLocalizedContext(
            languageTag = appLanguageTag.value,
            forceTarget = false,
        )
        val _ = runRoutineFromTrigger(
            routineId = pending.routineId,
            triggerSource = LocalizedQuickRoutines.localizedTriggerSource(
                context = localizedContext,
                source = pending.triggerSource,
            ),
            userInitiated = true,
        )
    }

    private fun resolveLocalizedContext(
        languageTag: String,
        forceTarget: Boolean,
    ): Context {
        val base = LocalizedContextProvider.wrap(app)
        return if (languageTag.isNotBlank() || forceTarget) {
            AppLocaleController.createTargetLocaleContext(base, languageTag)
        } else {
            base
        }
    }

    fun consumePendingLoginDestination() {
        pendingLoginDestination.value = null
    }

    fun dismissPendingTeleport() {
        pendingTeleportPrompt.value = null
    }

    fun confirmPendingTeleport() {
        val dest = pendingTeleportPrompt.value ?: return
        if (session.state.value != ConnectionState.CONNECTED) return
        if (rlvaEnabled.value && !session.rlva.canTeleportLocation()) return
        pendingTeleportPrompt.value = null
        preTeleportReadinessCoordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = dest.region,
                regionName = dest.region,
                x = dest.x,
                y = dest.y,
                z = dest.z,
                origin = PreTeleportOrigin.EXTERNAL_CONFIRM,
                executeTeleport = {
                    session.teleport(dest.region, dest.x.toFloat(), dest.y.toFloat(), dest.z.toFloat())
                },
            ),
        )
    }

    fun toggleMasterMute() {
        setAudio { it.copy(masterMuted = !it.masterMuted) }
    }

    fun setAudio(change: (AudioSettings) -> AudioSettings) {
        val n = change(audioSettings.value)
        prefs.masterMuted = n.masterMuted
        prefs.masterVolume = n.masterVolume
        prefs.soundOn = n.soundOn
        prefs.soundVolume = n.soundVolume
        prefs.musicOn = n.musicOn
        prefs.musicVolume = n.musicVolume
        prefs.mediaOn = n.mediaOn
        prefs.mediaVolume = n.mediaVolume
        prefs.mediaFilterEnabled = n.mediaFilterEnabled
        prefs.uiSoundsOn = n.uiSoundsOn
        prefs.uiSoundsVolume = n.uiSoundsVolume
        prefs.uiSoundsChatOn = n.chatSoundsOn
        prefs.uiSoundsImAndGroupsOn = n.imAndGroupSoundsOn
        prefs.uiSoundsInventoryAndCommerceOn = n.inventoryAndCommerceSoundsOn
        prefs.uiSoundsWorldEventsOn = n.worldEventSoundsOn
        prefs.uiSoundsCameraAndUiOn = n.cameraAndUiSoundsOn
        prefs.uiInteractionSoundsOn = n.uiInteractionSoundsOn
        prefs.uiPackAudioThemeEnabled = n.uiPackAudioThemeEnabled
        prefs.earsAtCamera = n.earsAtCamera
        prefs.headTrackedSpatialAudio = n.headTrackedSpatialAudio
        prefs.environmentAcousticsEnabled = n.environmentAcousticsEnabled
        prefs.soundRadarMode = n.soundRadarMode
        if (_hudClusterVisibility.value.soundRadarMode != n.soundRadarMode) {
            _hudClusterVisibility.update { it.copy(soundRadarMode = n.soundRadarMode) }
        }
        prefs.spokenReadoutEnabled = n.spokenReadoutEnabled
        prefs.spokenReadoutVolume = n.spokenReadoutVolume
        prefs.spokenReadoutRate = n.spokenReadoutRate
        prefs.spokenReadoutHeadsetOnly = n.spokenReadoutHeadsetOnly
        prefs.spokenReadoutLocalChat = n.spokenReadoutLocalChat
        prefs.spokenReadoutPrivateIm = n.spokenReadoutPrivateIm
        prefs.spokenReadoutGroupChat = n.spokenReadoutGroupChat
        prefs.spokenReadoutRadarAlerts = n.spokenReadoutRadarAlerts
        prefs.spokenReadoutScriptDialogs = n.spokenReadoutScriptDialogs
        audioSettings.value = n
        uiSounds.onSettingsChanged(n)
        spokenReadout.onSettingsChanged(n)
    }

    fun setSpokenReadoutEnabled(enabled: Boolean) {
        setAudio { it.copy(spokenReadoutEnabled = enabled) }
    }

    fun setPalette(key: String) {
        val resolved = ViewerHostBridge.resolvePaletteKey(key)
        prefs.paletteKey = resolved
        palette.value = resolved
        if (customTheme.value != null || prefs.customThemeJson.isNotBlank()) {
            prefs.customThemeJson = ""
            customTheme.value = null
        }
        layoutPackController.updatePalette(resolved)
    }

    /** Updates the in-memory custom theme immediately for live preview across the app. */
    fun setCustomThemePreview(theme: CustomTheme?) {
        customTheme.value = theme?.copy(
            version = CustomThemeJsonCodec.SCHEMA_VERSION,
            active = true,
            name = theme.name.take(CustomThemeJsonCodec.MAX_THEME_NAME_LENGTH),
        )
    }

    /** Reverts any unsaved in-memory custom theme preview back to the last persisted theme. */
    fun discardCustomThemePreview() {
        customTheme.value = CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
    }

    /** Persists [theme] to [Prefs] as version 1 JSON and activates it immediately. */
    fun saveCustomTheme(theme: CustomTheme) {
        val normalized = theme.copy(
            version = CustomThemeJsonCodec.SCHEMA_VERSION,
            active = true,
            name = CustomThemeJsonCodec.normalizeThemeName(theme.name, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER))),
        )
        prefs.customThemeJson = CustomThemeJsonCodec.toJsonString(
            normalized,
            pretty = false,
            localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)),
        )
        customTheme.value = normalized
    }

    /**
     * Validates and imports a version 1 custom theme JSON string.
     * Fails closed on invalid/oversized/unsupported payloads, leaving the active theme intact.
     */
    fun importCustomThemeJson(json: String): ThemeValidationResult {
        val validation = CustomThemeJsonCodec.validateThemeJson(json, localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
        if (validation.valid && validation.theme != null) {
            saveCustomTheme(validation.theme)
        }
        return validation
    }

    /** Clears any active custom theme override and restores the selected base palette. */
    fun resetCustomTheme() {
        prefs.customThemeJson = ""
        customTheme.value = null
    }

    fun setLayout(key: String) {
        val resolvedKey = ViewerHostBridge.resolveLayoutPackKey(key)
        val changed = resolvedKey != layout.value
        val outcome = layoutPackController.switchPack(resolvedKey, palette.value)
        if (outcome.switched) inventoryPaneCoordinator.disposeAllSecondaryPanes()
        prefs.layoutKey = resolvedKey
        layout.value = resolvedKey
        if (changed) {
            uiSounds.playInteraction(UiInteractionSound.LAYOUT_SWITCH, ViewerHostBridge.resolveLayoutPackNavChrome(resolvedKey))
        }
    }

    fun setLayoutPanelVisible(panelId: String, visible: Boolean) {
        layoutPackController.setPanelVisible(panelId, visible)
    }

    fun updateLayoutViewport(
        widthDp: Int,
        heightDp: Int,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ) {
        layoutPackController.updateViewport(LpViewport(widthDp = widthDp, heightDp = heightDp), headerHeightDp)
    }

    fun floatLayoutPanel(
        panelId: String,
        rect: LpRect? = null,
        persist: Boolean = true,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ) {
        layoutPackController.floatPanel(
            panelId = panelId,
            rect = rect,
            persist = persist,
            headerHeightDp = headerHeightDp,
        )
    }

    /** Flushes any pending transient layout edits (such as floater drag/resize) to [Prefs]. */
    fun commitLayoutState() {
        layoutPackController.commitLayoutState()
    }

    fun focusLayoutPanel(panelId: String) {
        layoutPackController.focusPanel(panelId)
    }

    fun minimiseLayoutPanel(panelId: String) {
        layoutPackController.minimisePanel(panelId)
    }

    fun unminimiseLayoutPanel(panelId: String) {
        layoutPackController.unminimisePanel(panelId)
    }

    fun closeLayoutPanel(panelId: String) {
        layoutPackController.closePanel(panelId)
        if (LpLayoutModel.isSecondaryInventoryPanelId(panelId)) {
            inventoryPaneCoordinator.disposePane(panelId)
        }
    }

    /**
     * Opens a new desktop inventory floating window (`inventory`, then `inventory#2..#4`),
     * automatically enabling desktop floaters mode when needed. Returns the opened panel id,
     * or `null` if the maximum number of concurrent inventory floaters is already open.
     */
    fun openNewInventoryWindow(): String? {
        if (!desktopFloatersEnabled.value) {
            setDesktopFloatersEnabled(true)
        }
        return layoutPackController.openNewInventoryFloater()
    }

    /**
     * Closes every open desktop inventory floating window and clears secondary pane state
     * while preserving the primary inventory path.
     */
    fun closeAllInventoryWindows() {
        layoutPackController.closeAllInventoryFloaters()
        inventoryPaneCoordinator.disposeAllSecondaryPanes()
    }

    fun toggleLayoutPanelShaded(panelId: String) {
        layoutPackController.togglePanelShaded(panelId)
    }

    fun setDesktopFloatersEnabled(enabled: Boolean) {
        prefs.desktopFloatersEnabled = enabled
        desktopFloatersEnabled.value = enabled
    }

    fun setCrtEffectsEnabled(enabled: Boolean) {
        prefs.crtEffectsEnabled = enabled
        crtEffectsEnabled.value = enabled
    }

    fun setGlassEffectsEnabled(enabled: Boolean) {
        prefs.glassEffectsEnabled = enabled
        glassEffectsEnabled.value = enabled
    }

    fun setLargeTypeEnabled(enabled: Boolean) {
        prefs.largeTypeEnabled = enabled
        largeTypeEnabled.value = enabled
    }

    fun setCompactDensityEnabled(enabled: Boolean) {
        prefs.compactDensityEnabled = enabled
        compactDensityEnabled.value = enabled
    }

    fun setAppLanguage(tag: String) {
        val normalized = AppLocaleController.writeStoredTag(prefs, tag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            prefs.appLocaleMigratedToPlatform = true
        }
        appLanguageTag.value = normalized
        AppLocaleController.applyAppLocaleAndRefresh(
            context = app,
            languageTag = normalized,
            onRefresh = { ctx -> if (!ViewerHostBridge.enqueueLocaleRefresh(ctx)) LocaleRefreshCoordinator.refresh(ctx) },
        )
        refreshChatTranslationTargetLocale(app)
        syncAgentLanguageToSession()
    }

    fun setShareLanguageWithObjects(enabled: Boolean) {
        prefs.shareLanguageWithObjects = enabled
        _shareLanguageWithObjects.value = enabled
        syncAgentLanguageToSession()
    }

    internal fun syncAgentLanguageToSession(
        systemLocale: Locale = AppLocaleController.resolveSystemLocale(app),
    ) {
        val languageCode = AppLanguages.toSecondLifeLanguageCode(
            selectedTag = appLanguageTag.value,
            systemLocale = systemLocale,
        )
        session.updateAgentLanguage(
            language = languageCode,
            isPublic = _shareLanguageWithObjects.value,
        )
    }

    fun syncAppLanguageTagFromPlatform(tag: String) {
        appLanguageTag.value = AppLocaleController.normalizeStoredTag(tag)
        refreshChatTranslationTargetLocale(app)
        syncAgentLanguageToSession()
    }

    fun refreshChatTranslationTargetLocale(refreshContext: Context = app) {
        val following = prefs.isChatTranslationFollowingAppLanguage
        chatTranslationFollowsAppLanguage.value = following
        if (following) {
            chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(refreshContext)
        }
    }

    fun refreshParcelAudioLocale(refreshContext: Context = app) {
        parcelAudio.refreshLocale(refreshContext)
        parcelAudioLocaleRefresh.value += 1
    }

    fun refreshVoiceLiveCaptionsLocale(refreshContext: Context = app) {
        voiceLiveCaptions.refreshLocale(refreshContext)
    }

    fun refreshSpokenReadoutLocale(refreshContext: Context = app) {
        spokenReadout.refreshLocale(AppLocaleController.resolveEffectiveLocale(refreshContext))
    }

    fun refreshVoiceTelecomLocale(refreshContext: Context = app) {
        voiceTelecomCoordinator.refreshLocale(refreshContext)
    }

    fun refreshRentRemindersLocale(refreshContext: Context = app) {
        landWatchdog.refreshLocale(refreshContext)
    }

    fun setDynamicSkyIbl(on: Boolean) {
        prefs.dynamicSkyIbl = on
        dynamicSkyIbl.value = on
    }
    fun setShadowDetail(v: Int) {
        prefs.shadowDetail = v
        shadowDetail.value = prefs.shadowDetail
    }
    fun setGlowOn(on: Boolean) {
        prefs.glowOn = on
        glowOn.value = on
    }
    fun setBounceLightLevel(v: Int) {
        prefs.bounceLightLevel = v
        bounceLightLevel.value = prefs.bounceLightLevel
    }
    fun setAdaptiveExposure(on: Boolean) {
        prefs.adaptiveExposure = on
        adaptiveExposure.value = on
    }

    fun setShowHoverText(enabled: Boolean) {
        prefs.showHoverText = enabled
        showHoverText.value = enabled
    }

    fun setShowAvatarNameplates(enabled: Boolean) {
        prefs.showAvatarNameplates = enabled
        showAvatarNameplates.value = enabled
    }

    fun setHideLookAtFromOthers(enabled: Boolean) {
        prefs.hideLookAtFromOthers = enabled
        hideLookAtFromOthers.value = enabled
        syncLookAtPrivacyToSession()
    }

    fun setDontSendAnyLookAt(enabled: Boolean) {
        prefs.dontSendAnyLookAt = enabled
        dontSendAnyLookAt.value = enabled
        syncLookAtPrivacyToSession()
    }

    fun setShowLookAtCrosshairs(enabled: Boolean) {
        prefs.showLookAtCrosshairs = enabled
        showLookAtCrosshairs.value = enabled
    }

    fun setShowLookAtNames(enabled: Boolean) {
        prefs.showLookAtNames = enabled
        showLookAtNames.value = enabled
    }

    fun setHideOwnLookAtCrosshair(enabled: Boolean) {
        prefs.hideOwnLookAtCrosshair = enabled
        hideOwnLookAtCrosshair.value = enabled
    }

    fun setShowLookAtLines(enabled: Boolean) {
        prefs.showLookAtLines = enabled
        showLookAtLines.value = enabled
    }

    private fun syncLookAtPrivacyToSession() {
        session.setLookAtPrivacyPolicy(
            LookAtPrivacyPolicy(
                dontSendLookAtToOthers = hideLookAtFromOthers.value,
                dontSendAnyLookAt = dontSendAnyLookAt.value,
            ),
        )
    }

    fun setShowChatBubbles(enabled: Boolean) {
        prefs.showChatBubbles = enabled
        showChatBubbles.value = enabled
    }

    fun setChatBubbleOpacity(opacity: Float) {
        prefs.chatBubbleOpacity = opacity
        chatBubbleOpacity.value = prefs.chatBubbleOpacity
    }

    fun setChatBubbleFadeSeconds(seconds: Int) {
        prefs.chatBubbleFadeSeconds = seconds
        chatBubbleFadeSeconds.value = prefs.chatBubbleFadeSeconds
    }

    fun setShowObjectChatBubbles(enabled: Boolean) {
        prefs.showObjectChatBubbles = enabled
        showObjectChatBubbles.value = enabled
    }

    fun setShowPropertyLines(enabled: Boolean) {
        prefs.showPropertyLines = enabled
        showPropertyLines.value = enabled
        renderDebugFilter.value = renderDebugFilter.value.copy(showPropertyLines = enabled)
    }

    fun setShowLandOwners(enabled: Boolean) {
        prefs.showLandOwners = enabled
        showLandOwners.value = enabled
        renderDebugFilter.value = renderDebugFilter.value.copy(showLandOwners = enabled)
    }

    fun setBanLineMode(mode: BanLineMode) {
        prefs.banLineMode = mode
        banLineMode.value = mode
        renderDebugFilter.value = renderDebugFilter.value.copy(banLineMode = mode)
    }

    fun setPrivacyShieldManualEnabled(enabled: Boolean) {
        privacyShieldController.setManualEnabled(enabled)
    }

    fun onScreenRecordingStateChanged(
        sourceToken: Any,
        recordingVisible: Boolean,
    ) {
        privacyShieldController.onScreenRecordingStateChanged(sourceToken, recordingVisible)
    }

    fun onScreenRecordingStateChanged(recordingVisible: Boolean) {
        privacyShieldController.onScreenRecordingStateChanged(recordingVisible)
    }

    fun onScreenCaptured() {
        privacyShieldController.onScreenCaptured()
    }

    fun dismissPrivacyShieldScreenshotNotice() {
        privacyShieldController.dismissScreenshotNotice()
    }

    fun syncPrivacyShieldFromPrefs() {
        privacyShieldController.syncFromPersistedManualEnabled(prefs.privacyShieldManualEnabled)
    }

    /**
     * Enables or disables Pocket 3D-Off mode, persisting the choice without altering saved Wi-Fi
     * graphics preferences (`maxTextureDimension`, `keepWorldSceneInBackground`, etc.).
     */
    fun setPocketModeEnabled(enabled: Boolean) {
        prefs.pocketModeEnabled = enabled
        val changed = _pocketModeEnabled.value != enabled
        applyPocketModeRuntime(enabled)
        _pocketModeEnabled.value = enabled
        if (enabled) {
            cancelBackgroundWorldTeardown()
        } else if (!appInForeground.value && !keepWorldSceneInBackground.value) {
            scheduleBackgroundWorldTeardown()
        }
        if (changed) {
            bugReporter.recordBreadcrumb("lifecycle", if (enabled) "Pocket 3D-Off enabled" else "Pocket 3D-Off disabled")
        }
        requestQuickSettingsTilesRefresh(app)
    }

    fun togglePocketMode(): Boolean {
        val next = !_pocketModeEnabled.value
        setPocketModeEnabled(next)
        return next
    }

    fun syncPocketModeFromPrefs() {
        val persisted = prefs.pocketModeEnabled
        if (_pocketModeEnabled.value != persisted) {
            applyPocketModeRuntime(persisted)
            _pocketModeEnabled.value = persisted
            if (persisted) {
                cancelBackgroundWorldTeardown()
            }
            requestQuickSettingsTilesRefresh(app)
        }
    }

    private fun applyPocketModeRuntime(enabled: Boolean) {
        // Update the mounted engine before publishing the host state that unmounts WorldScreen.
        // A composable effect can otherwise be disposed before it suppresses headless warmup.
        currentActiveWorldRenderEngine()?.pocketModeEnabled = enabled
        textures.setSceneFetchPaused(enabled)
        meshes.setSceneFetchPaused(enabled)
        session.setPocketModeEnabled(enabled)
    }

    fun setAntiAliasingMode(mode: AntiAliasingMode) {
        prefs.antiAliasingMode = mode
        antiAliasingMode.value = mode
    }

    fun setSsaoQuality(quality: SsaoQuality) {
        prefs.ssaoQuality = quality
        ssaoQuality.value = quality
    }

    fun setSsrEnabled(enabled: Boolean) {
        prefs.ssrEnabled = enabled
        ssrEnabled.value = enabled
    }

    fun setPbrMaterialsEnabled(enabled: Boolean) {
        prefs.pbrMaterialsEnabled = enabled
        pbrMaterialsEnabled.value = enabled
    }

    fun setRlvaEnabled(on: Boolean) {
        prefs.rlvaEnabled = on
        rlvaEnabled.value = on
        session.setRlvaEnabled(on)
    }

    fun setLovenseEnabled(on: Boolean) {
        prefs.lovenseEnabled = on
        val updated = lovenseConfig.value.copy(enabled = on).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    fun setLslBridgeEnabled(enabled: Boolean) {
        prefs.lslBridgeEnabled = enabled
        val updated = lslBridgeConfig.value.copy(enabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeFlightAssist(enabled: Boolean) {
        prefs.lslBridgeFlightAssistEnabled = enabled
        val updated = lslBridgeConfig.value.copy(flightAssistEnabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeMoveLock(enabled: Boolean) {
        prefs.lslBridgeMoveLockEnabled = enabled
        val updated = lslBridgeConfig.value.copy(moveLockEnabled = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun setLslBridgeMoveLockAutoRelease(enabled: Boolean) {
        prefs.lslBridgeMoveLockAutoRelease = enabled
        val updated = lslBridgeConfig.value.copy(moveLockAutoRelease = enabled).normalized()
        lslBridgeConfig.value = updated
        session.configureLslBridge(updated)
    }

    fun reconnectLslBridge(): Boolean = session.reconnectLslBridge()

    fun updateLovenseEndpoint(
        host: String,
        httpPort: Int,
        httpsPort: Int,
        useHttps: Boolean,
    ) {
        val cleanHost = host.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
        val cleanHttpPort = httpPort.coerceIn(1, 65535)
        val cleanHttpsPort = httpsPort.coerceIn(1, 65535)
        prefs.lovenseHost = cleanHost
        prefs.lovenseHttpPort = cleanHttpPort
        prefs.lovenseHttpsPort = cleanHttpsPort
        prefs.lovenseUseHttps = useHttps
        val updated = lovenseConfig.value.copy(
            host = cleanHost,
            httpPort = cleanHttpPort,
            httpsPort = cleanHttpsPort,
            useHttps = useHttps,
        ).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    fun setLovenseIntensityCap(cap: Int) {
        val clamped = cap.coerceIn(LovenseConfig.MIN_INTENSITY_CAP, LovenseConfig.MAX_INTENSITY_CAP)
        prefs.lovenseIntensityCap = clamped
        val updated = lovenseConfig.value.copy(intensityCap = clamped).normalized()
        lovenseConfig.value = updated
        session.configureLovense(updated)
    }

    suspend fun discoverLovenseToys(): LovenseApiResult = session.lovense.discoverToys()

    suspend fun sendLovenseTestPulse(): LovenseApiResult = session.lovense.sendTestPulse()

    fun panicStopLovense() = session.lovense.panicStop()

    fun resumeLovense() = session.lovense.resume()

    fun approveLovensePrompt(
        objectId: UUID,
        approveOwnerForSession: Boolean = false,
        trustOwnerPermanently: Boolean = false,
    ) {
        val updatedTrusted = session.lovense.approvePrompt(
            objectId = objectId,
            approveOwnerForSession = approveOwnerForSession,
            trustOwnerPermanently = trustOwnerPermanently,
        )
        if (trustOwnerPermanently) {
            prefs.saveLovenseTrustedOwners(updatedTrusted)
            lovenseConfig.value = lovenseConfig.value.copy(trustedOwners = updatedTrusted)
        }
    }

    fun denyLovensePrompt(objectId: UUID) = session.lovense.denyPrompt(objectId)

    fun revokeLovenseObject(objectId: UUID) = session.lovense.revokeObject(objectId)

    fun revokeLovenseOwner(ownerId: UUID) {
        val updatedTrusted = session.lovense.revokeOwner(ownerId)
        prefs.saveLovenseTrustedOwners(updatedTrusted)
        lovenseConfig.value = lovenseConfig.value.copy(trustedOwners = updatedTrusted)
    }

    fun setRlvaOwnerVerificationMode(mode: RlvaOwnerVerificationMode) {
        prefs.rlvaOwnerVerificationMode = mode
        rlvaOwnerVerificationMode.value = mode
        session.setRlvaOwnerVerificationMode(mode)
    }

    fun addRlvaTrustedOwner(ownerId: UUID): Boolean {
        if (ownerId == RlvaEngine.NULL_UUID) return false
        val updated = rlvaTrustedOwners.value + ownerId
        prefs.saveRlvaTrustedOwners(updated)
        rlvaTrustedOwners.value = updated
        session.setRlvaTrustedOwners(updated)
        return true
    }

    fun removeRlvaTrustedOwner(ownerId: UUID) {
        val updated = rlvaTrustedOwners.value - ownerId
        prefs.saveRlvaTrustedOwners(updated)
        rlvaTrustedOwners.value = updated
        session.setRlvaTrustedOwners(updated)
    }

    fun setRlvaTrustPolicy(policy: RlvaTrustPolicy) {
        prefs.saveRlvaTrustPolicy(policy)
        rlvaTrustPolicy.value = policy
        session.setRlvaTrustPolicy(policy)
    }

    fun setRlvaTrustPreset(preset: RlvaTrustPreset) {
        val policy = RlvaTrustPolicy.forPreset(preset)
        setRlvaTrustPolicy(policy)
        when (preset) {
            RlvaTrustPreset.STRICT_OWNER_ONLY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
            RlvaTrustPreset.ROLEPLAY_RELAY -> setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
            RlvaTrustPreset.FURNITURE_SAFE, RlvaTrustPreset.CUSTOM -> Unit
        }
    }

    fun setRlvaCategoryAllowed(category: RlvaCommandCategory, allowed: Boolean) {
        val updated = rlvaTrustPolicy.value.withCategoryAllowed(category, allowed)
        setRlvaTrustPolicy(updated)
    }

    fun trustRlvaOwnerFromLog(ownerId: UUID): Boolean {
        if (!addRlvaTrustedOwner(ownerId)) return false
        if (rlvaOwnerVerificationMode.value == RlvaOwnerVerificationMode.OWNER_ONLY) {
            setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.TRUSTED_OWNERS)
        }
        return true
    }

    fun releaseRlvaObject(objectId: UUID) {
        session.releaseRlvaObject(objectId)
    }

    fun clearAllRlvaRestrictions() {
        session.clearRlvaRestrictions()
    }

    fun clearRlvaAuditLog() {
        session.clearRlvaAuditLog()
    }

    fun applyRenderMemoryBudget(requestedVramMb: Int) {
        val profile = MemoryBudgetProfile.forAndroidContext(
            context = app,
            vramBudgetMb = requestedVramMb,
            deviceTier = deviceTier,
        )
        memoryBudgetProfile = profile
        sharedRenderPool.applyBudgetProfile(profile)
        meshes.updateCacheLimits(
            maxRawCacheBytes = profile.meshRawCacheBytes,
            maxDecodedEntries = profile.meshDecodedCacheEntries,
            maxDecodedCacheBytes = profile.meshDecodedCacheBytes,
        )
        materials.updateCacheLimits(profile.materialCacheBytes)
        sculpts.updateCacheLimits(profile.sculptCacheBytes)
        textures.updateCacheLimits(
            maxDecodedCacheBytes = minOf(
                profile.textureDecodedCacheBytes,
                textureMemoryTier.maxDecodedCacheBytes,
            ),
            maxMipCacheBytes = minOf(
                profile.textureMipCacheBytes,
                textureMemoryTier.maxMipCacheBytes,
            ),
            maxStagedRawBytes = profile.textureStagedRawBytes,
        )
        legacyMaterials.updateCacheLimits(profile.legacyMaterialCacheEntries)
        animations.updateCacheLimits(profile.animCacheBytes)
        sounds.updateCacheLimits(profile.soundRawCacheBytes)
        soundController.updateCacheLimits(profile.soundPcmCacheBytes)
        backgroundCache.updateCacheLimits(profile.backgroundPendingWriteBytes)
        streamingCache.updateCacheLimits(profile.coilMemoryCacheBytes)
        mapTileLoader.updateCacheLimits(maxMemoryBytes = profile.mapTileCacheBytes)
    }

    private fun mapTileMaxDimensionPx(tier: DeviceTier): Int = if (tier == DeviceTier.CONSTRAINED) {
        MapTileLoader.CONSTRAINED_MAX_TILE_DIMENSION_PX
    } else {
        MapTileLoader.DEFAULT_MAX_TILE_DIMENSION_PX
    }

    fun setVramBudgetMb(mb: Int) {
        prefs.vramBudgetMb = mb
        vramBudgetMb.value = prefs.vramBudgetMb
        applyRenderMemoryBudget(prefs.vramBudgetMb)
    }

    fun applyRuntimeMaxTextureDimension(dimension: Int) {
        val prev = textures.maxDimension
        textures.updateMaxDimension(dimension)
        val current = textures.maxDimension
        val _ = sharedRenderPool.onMaxTextureDimensionChanged(prev, current)
        if (prev != current) {
            val _ = activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                flushTextures = true,
                flushGeometry = false,
            )
        }
    }

    fun applyMaxTextureDimension(dimension: Int) {
        val ceiling = minOf(
            TextureFetcher.MAX_SUPPORTED_DIMENSION,
            textureMemoryTier.maxAllowedDimension,
            textures.tierMaxDimension,
            textures.hardwareMaxDimension,
        )
        maxTextureDimension.value = dimension.coerceIn(
            TextureFetcher.MIN_PRELOAD_MIP_DIM.coerceAtMost(ceiling),
            ceiling,
        )
        syncCellularDataSaverRuntime()
    }

    /**
     * Re-evaluates runtime texture resolution caps and predictive preloader state from the active
     * [cellularDataSaverMode], [cellularDataSaverPreset], and [isMeteredNetwork] without ever
     * mutating saved user Wi-Fi preferences (`prefs.maxTextureDimension` or
     * `prefs.predictiveTexturePreloading`).
     */
    fun syncCellularDataSaverRuntime() {
        val saverActive = CellularDataSaverPolicy.isActive(
            mode = cellularDataSaverMode.value,
            isMeteredNetwork = networkMonitor.isMetered.value,
        )
        _cellularDataSaverActive.value = saverActive
        val targetDimension = CellularDataSaverPolicy.effectiveMaxTextureDimension(
            savedDimension = prefs.maxTextureDimension,
            saverActive = saverActive,
            preset = cellularDataSaverPreset.value,
        )
        applyRuntimeMaxTextureDimension(targetDimension)
    }

    fun setMaxTextureDimension(dimension: Int) {
        prefs.maxTextureDimension = dimension
        applyMaxTextureDimension(prefs.maxTextureDimension)
    }

    fun setMaxAvatarComplexity(arc: Int) {
        prefs.maxAvatarComplexity = arc
        maxAvatarComplexity.value = prefs.maxAvatarComplexity
    }

    fun setAvatarPhysicsDetail(detail: Float) {
        prefs.avatarPhysicsDetail = detail
        avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
    }

    fun setAlwaysShowFriends(enabled: Boolean) {
        prefs.alwaysShowFriends = enabled
        alwaysShowFriends.value = prefs.alwaysShowFriends
    }

    fun setAvatarOverride(
        avatarId: UUID,
        override: AvatarRenderOverride,
        displayName: String? = null,
    ) {
        val resolvedName = displayName?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.knownName(avatarId)?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.friends.value.firstOrNull { it.id == avatarId }?.name?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
            ?: session.nearby.value.firstOrNull { it.id == avatarId }?.name?.trim()?.takeIf { it.isNotEmpty() && it != "—" }
        val updatedRecords = avatarOverrideRecords.updateAndGet { map ->
            AvatarOverrideCodec.applyRecordLruUpdate(
                current = map,
                avatarId = avatarId,
                override = override,
                displayName = resolvedName,
            )
        }
        avatarOverrides.value = updatedRecords.mapValues { it.value.override }
        prefs.saveAvatarOverrideRecords(updatedRecords)
    }

    fun clearAvatarOverrides() {
        avatarOverrideRecords.value = emptyMap()
        avatarOverrides.value = emptyMap()
        prefs.saveAvatarOverrideRecords(emptyMap())
    }

    /** Temporarily derender an object, avatar, texture, or sound until logout or region change. */
    fun derenderTemporary(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
        return assetBlacklistStore.addTemporary(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
    }

    /** Permanently blacklist an object, avatar, texture, or sound and persist it for the active account/grid. */
    fun derenderPermanent(
        id: UUID,
        name: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName ?: "—"
        val added = assetBlacklistStore.addPermanent(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
        if (added) {
            prefs.saveAssetBlacklist(
                activeAccountKey(),
                assetBlacklistStore.state.value.permanentEntries,
                legacyActiveAccountKey(),
            )
        }
        return added
    }

    /** Remove an entry from either temporary or permanent blacklist so it restores on the next render frame. */
    fun removeFromAssetBlacklist(id: UUID): Boolean {
        val removed = assetBlacklistStore.remove(id)
        if (removed) {
            griefGuard.markSessionExempt(id)
            prefs.saveAssetBlacklist(
                activeAccountKey(),
                assetBlacklistStore.state.value.permanentEntries,
                legacyActiveAccountKey(),
            )
        }
        return removed
    }

    /** Clear all temporary session-only derenders immediately. */
    fun clearTemporaryDerenders(): Boolean {
        val cleared = assetBlacklistStore.clearTemporary()
        griefGuard.onSessionOrRegionReset()
        return cleared
    }

    /**
     * Re-adds a previously removed temporary or permanent [entry] (for example from an Undo
     * snackbar), persisting permanent blacklist updates and revoking any session exemption.
     */
    fun restoreBlacklistEntry(
        entry: AssetBlacklistEntry,
        isPermanent: Boolean,
    ): Boolean {
        val selfId = session.selfId
        if (!AssetBlacklistStore.isValidTarget(entry.id, selfId)) return false
        val added = if (isPermanent) {
            assetBlacklistStore.addPermanent(entry = entry, selfAvatarId = selfId)
        } else {
            assetBlacklistStore.addTemporary(entry = entry, selfAvatarId = selfId)
        }
        if (added) {
            val _ = griefGuard.revokeSessionExempt(entry.id)
            if (isPermanent) {
                prefs.saveAssetBlacklist(
                    activeAccountKey(),
                    assetBlacklistStore.state.value.permanentEntries,
                    legacyActiveAccountKey(),
                )
            }
        }
        return added
    }

    /**
     * Re-inserts previously cleared temporary derenders preserving original timestamps and region
     * names without overwriting newer permanent entries or derendering the local avatar.
     */
    fun restoreTemporaryDerenders(entries: List<AssetBlacklistEntry>): Int {
        val restored = assetBlacklistStore.restoreTemporary(
            entries = entries,
            selfAvatarId = session.selfId,
        )
        if (restored > 0) {
            for (entry in entries) {
                val _ = griefGuard.revokeSessionExempt(entry.id)
            }
        }
        return restored
    }

    /** Record the resident's decision for a pending media domain prompt, persisting permanent choices. */
    fun respondToMediaFilterPrompt(domain: String, decision: MediaDomainDecision) {
        val updatedRules = mediaDomainFilterStore.resolvePrompt(domain, decision)
        if (updatedRules != null) {
            prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        }
    }

    /** Add a domain to the active account's persistent media allowlist. */
    fun addAllowedMediaDomain(rawDomain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.addAllowedDomain(rawDomain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Add a domain to the active account's persistent media blocklist. */
    fun addBlockedMediaDomain(rawDomain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.addBlockedDomain(rawDomain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Remove a domain from the active account's persistent media allowlist. */
    fun removeAllowedMediaDomain(domain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.removeAllowedDomain(domain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Remove a domain from the active account's persistent media blocklist. */
    fun removeBlockedMediaDomain(domain: String): Boolean {
        val updatedRules = mediaDomainFilterStore.removeBlockedDomain(domain) ?: return false
        prefs.saveMediaFilterRules(activeAccountKey(), updatedRules, legacyActiveAccountKey())
        return true
    }

    /** Clear all session-only Allow Once / Deny Once media filter decisions. */
    fun clearMediaFilterSessionDecisions() {
        mediaDomainFilterStore.clearSessionDecisions()
    }

    /** Evaluate [url] against the active account's media domain filter, optionally queueing a prompt. */
    fun evaluateMediaDomain(
        url: String,
        source: MediaFilterSource,
        promptIfUnknown: Boolean = true,
    ): MediaDomainEvaluation {
        val evaluation = mediaDomainFilterStore.evaluateUrl(url, filterEnabled = audioSettings.value.mediaFilterEnabled)
        if (evaluation == MediaDomainEvaluation.PROMPT_REQUIRED && promptIfUnknown) {
            val _ = mediaDomainFilterStore.requestPrompt(url, source, parcelKey = null)
        }
        return evaluation
    }

    /** Toggle the strictly in-memory Grief Panic Shield without mutating saved user preferences. */
    fun setGriefPanicShieldActive(active: Boolean) {
        griefPanicShieldController.setActive(active)
    }

    /** Toggle the one-tap Grief Panic Shield and return the new active state. */
    fun toggleGriefPanicShield(): Boolean = griefPanicShieldController.toggle()

    /** Arm or clear the strictly in-memory Safe Arrival render override without mutating Prefs. */
    fun setSafeArrivalOverrideActive(active: Boolean, targetRegionName: String? = null) {
        if (active) {
            safeArrivalOverrideController.activate(targetRegionName)
        } else {
            safeArrivalOverrideController.deactivate()
        }
    }

    /** Restore exact saved render settings after arriving in Safe Arrival mode. */
    fun restoreNormalVisualsFromSafeArrival() {
        safeArrivalOverrideController.deactivate()
    }

    /** Route a location/SLURL teleport through the shared pre-teleport crowd readiness coordinator. */
    fun requestPreTeleportLocation(
        regionName: String,
        x: Float = 128f,
        y: Float = 128f,
        z: Float = 25f,
        displayTitle: String = regionName,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ) {
        val target = regionName.trim()
        if (target.isEmpty() || session.state.value != ConnectionState.CONNECTED) return
        preTeleportReadinessCoordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = displayTitle.trim().takeIf { it.isNotEmpty() } ?: target,
                regionName = target,
                x = x.toInt(),
                y = y.toInt(),
                z = z.toInt(),
                origin = origin,
                executeTeleport = {
                    session.teleport(target, x, y, z)
                },
            ),
        )
    }

    /** Route a landmark teleport through the shared pre-teleport crowd readiness coordinator. */
    fun requestPreTeleportLandmark(
        assetId: UUID,
        landmarkName: String,
        regionName: String? = null,
        x: Int? = null,
        y: Int? = null,
        z: Int? = null,
        gridX: Int? = null,
        gridY: Int? = null,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val cachedResolved = session.resolvedLandmarks.value.values.firstOrNull { it.assetId == assetId }
        val resolvedRegionName = regionName?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedResolved?.regionName?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedGridX = gridX ?: cachedResolved?.gridX
        val resolvedGridY = gridY ?: cachedResolved?.gridY
        val resolvedX = x ?: cachedResolved?.localX?.toInt()
        val resolvedY = y ?: cachedResolved?.localY?.toInt()
        val resolvedZ = z ?: cachedResolved?.localZ?.toInt()
        preTeleportReadinessCoordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = landmarkName.trim().takeIf { it.isNotEmpty() } ?: (resolvedRegionName ?: "Landmark"),
                regionName = resolvedRegionName,
                x = resolvedX,
                y = resolvedY,
                z = resolvedZ,
                gridX = resolvedGridX,
                gridY = resolvedGridY,
                origin = origin,
                resolveTargetMetadata = if (resolvedRegionName == null && (resolvedGridX == null || resolvedGridY == null)) {
                    {
                        val parsed = session.fetchLandmarkAsset(assetId)
                        if (parsed != null) {
                            val gx = parsed.gridX.takeIf { parsed.regionHandle != 0L }
                            val gy = parsed.gridY.takeIf { parsed.regionHandle != 0L }
                            PreTeleportResolvedTarget(
                                regionName = if (gx != null && gy != null) {
                                    session.mapBlocks.value[gx to gy]?.name?.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                },
                                x = parsed.localX.toInt(),
                                y = parsed.localY.toInt(),
                                z = parsed.localZ.toInt(),
                                gridX = gx,
                                gridY = gy,
                            )
                        } else {
                            null
                        }
                    }
                } else {
                    null
                },
                executeTeleport = {
                    session.teleportToLandmark(assetId, landmarkName)
                },
            ),
        )
    }

    /** Route a teleport-history entry through the shared pre-teleport crowd readiness coordinator. */
    fun requestPreTeleportHistory(
        entry: TeleportHistoryEntry,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val gx = entry.gridX.takeIf { entry.regionHandle != 0L }
        val gy = entry.gridY.takeIf { entry.regionHandle != 0L }
        preTeleportReadinessCoordinator.requestTeleport(
            PreTeleportRequest(
                displayTitle = entry.regionName,
                regionName = entry.regionName,
                x = entry.x.toInt(),
                y = entry.y.toInt(),
                z = entry.z.toInt(),
                gridX = gx,
                gridY = gy,
                origin = origin,
                executeTeleport = {
                    if (!session.teleportToHistoryEntry(entry)) {
                        session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                    }
                },
            ),
        )
    }

    fun confirmPreTeleportSafeArrival(enableCrowdDiet: Boolean = false) {
        preTeleportReadinessCoordinator.confirmSafeArrival(enableCrowdDiet = enableCrowdDiet)
    }

    fun selectCrowdDietPreset(preset: CrowdDietPreset) {
        crowdDietController.selectPreset(preset)
    }

    fun computeCrowdDietPlan(
        preset: CrowdDietPreset = crowdDietController.state.value.preset,
        complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(),
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null,
    ): CrowdDietPlan = crowdDietController.buildPlan(
        preset = preset,
        complexityReport = complexityReport,
        scriptReport = scriptReport,
    )

    suspend fun startCrowdDiet(
        preset: CrowdDietPreset = crowdDietController.state.value.preset,
        complexityReport: AvatarComplexityReport? = resolveSelfAvatarComplexity(),
        scriptReport: app.linkpoint.core.model.AttachmentResourcesReport? = null,
    ): CrowdDietStartResult = crowdDietController.startCrowdDiet(
        preset = preset,
        complexityReport = complexityReport,
        scriptReport = scriptReport,
    )

    suspend fun restoreCrowdDietOutfit(): app.linkpoint.core.TryOnRevertResult = crowdDietController.restoreOutfit()

    fun clearCrowdDietNotice() {
        crowdDietController.clearNotice()
    }

    fun confirmPreTeleportNormal() {
        preTeleportReadinessCoordinator.confirmNormalTeleport()
    }

    fun skipAndRetryLaterPreTeleport() {
        preTeleportReadinessCoordinator.skipAndRetryLater()
    }

    fun cancelPreTeleportReadiness() {
        preTeleportReadinessCoordinator.cancel()
    }

    /**
     * Restore a GriefGuard-quarantined UUID immediately and exempt it for the remainder of this
     * session so legitimate emitters or sound systems are not re-quarantined.
     */
    fun restoreGriefGuardIncident(targetId: UUID): Boolean = griefGuard.restoreIncident(targetId) { removeFromAssetBlacklist(it) }

    /** Promote a staged GriefGuard temporary quarantine incident to the permanent Asset Blacklist. */
    fun promoteGriefGuardIncidentPermanent(incident: GriefGuardIncident): Boolean {
        val label = incident.objectName?.takeIf { it.isNotBlank() }
            ?: incident.offenderName?.takeIf { it.isNotBlank() }
            ?: incident.targetId.toString().take(8)
        val added = derenderPermanent(
            id = incident.targetId,
            name = label,
            type = incident.targetType,
        )
        if (added) {
            griefGuard.markPromotedPermanent(incident.targetId)
        }
        return added
    }

    /**
     * Launch `ReportAbuseDialog` pre-populated with offender, object, and region coordinate
     * metadata from a staged [GriefGuardIncident]. Never submits automatically.
     */
    fun openAbuseReportForIncident(incident: GriefGuardIncident) {
        openAbuseReport(
            AbuseReportTarget(
                abuserId = incident.offenderId,
                abuserName = incident.offenderName,
                objectId = incident.objectId,
                objectName = incident.objectName,
                position = incident.position,
                regionName = incident.regionName.takeIf { it.isNotBlank() && it != "—" },
                regionId = incident.regionId,
            ),
        )
    }

    /** Dismiss the active HUD quarantine toast/banner without restoring the quarantined source. */
    fun dismissGriefGuardBanner() {
        griefGuard.dismissLatestBanner()
    }

    fun setStereoPreviewEnabled(on: Boolean) {
        prefs.stereoPreviewEnabled = on
        stereoPreviewEnabled.value = on
    }

    fun setGpuSkinningEnabled(on: Boolean) {
        prefs.gpuSkinningEnabled = on
        gpuSkinningEnabled.value = on
    }

    fun setShadowResolutionScale(scale: Float) {
        prefs.shadowResolutionScale = scale
        shadowResolutionScale.value = prefs.shadowResolutionScale
    }

    fun setDrawDistanceMeters(meters: Float) {
        prefs.drawDistanceMeters = meters
        drawDistanceMeters.value = prefs.drawDistanceMeters
    }

    fun setMaxDrawnObjects(count: Int) {
        prefs.maxDrawnObjects = count
        maxDrawnObjects.value = prefs.maxDrawnObjects
    }

    fun setLodFactor(factor: Float) {
        prefs.lodFactor = factor
        lodFactor.value = prefs.lodFactor
    }

    fun setDynamicResolutionEnabled(on: Boolean) {
        prefs.dynamicResolutionEnabled = on
        dynamicResolutionEnabled.value = on
    }

    fun setBatterySaverEnabled(on: Boolean) {
        prefs.batterySaverEnabled = on
        batterySaverEnabled.value = on
        displayPowerMonitor.updateAppBatterySaver(on)
        hapticsController.onBatterySaverChanged(on)
    }

    fun setVSyncMode(mode: VSyncMode) {
        prefs.vsyncModeKey = mode.key
        vsyncMode.value = mode
    }

    fun setFrameRateCap(cap: FrameRateCap) {
        prefs.frameRateCapKey = cap.key
        _frameRateCap.value = cap
    }

    fun setPredictiveTexturePreloading(enabled: Boolean) {
        prefs.predictiveTexturePreloading = enabled
        predictiveTexturePreloading.value = enabled
        syncCellularDataSaverRuntime()
    }

    fun setKeepWorldSceneInBackground(enabled: Boolean) {
        prefs.keepWorldSceneInBackground = enabled
        keepWorldSceneInBackground.value = enabled
        if (enabled) {
            cancelBackgroundWorldTeardown()
        } else if (!appInForeground.value) {
            scheduleBackgroundWorldTeardown()
        }
    }

    fun setPictureInPictureEnabled(enabled: Boolean) {
        prefs.pictureInPictureEnabled = enabled
        pictureInPictureEnabled.value = enabled
    }

    fun setMaxBandwidthKbps(kbps: Int) {
        prefs.maxBandwidthKbps = kbps
        val applied = prefs.maxBandwidthKbps
        maxBandwidthKbps.value = applied
        session.setMaxBandwidthKbps(applied)
    }

    fun setAutoReconnect(on: Boolean) {
        prefs.autoReconnect = on
        autoReconnect.value = on
        if (!on) {
            companionSessionManager.cancelAllAutoReconnects()
            val wasAutoReconnectActive = autoReconnectController.isActive
            if (wasAutoReconnectActive && session.state.value != ConnectionState.CONNECTED) {
                userWantsConnected = false
                autoReconnectController.cancel()
                loginJob?.cancel()
                loginJob = null
                loginUi.value = LoginUi.Idle
                refreshActiveGrid()
                val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                session.clearReconnectSnapshot()
                session.clearVoiceContinuity()
                chatTranslationController.resetSessionState()
                chatIntelligenceController.resetSessionState()
                voiceLiveCaptions.resetForDisconnect()
                parcelAudio.resetMeteredAudioOverride()
                parcelAudio.clearReconnectMediaContinuity()
                clearUntilRelogGroupSnoozes()
                if (session.state.value != ConnectionState.DISCONNECTED) {
                    scope.launch {
                        session.cancelConnection()
                        stopSessionForegroundService()
                    }
                } else {
                    stopSessionForegroundService()
                }
                backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                    clearSessionNotifications()
                }
            } else {
                autoReconnectController.cancel()
                if (session.state.value == ConnectionState.DISCONNECTED) {
                    session.clearVoiceContinuity()
                    chatTranslationController.resetSessionState()
                    chatIntelligenceController.resetSessionState()
                    stopSessionForegroundService()
                }
            }
        }
    }

    fun setKeepWifiOn(on: Boolean) {
        prefs.keepWifiOn = on
        keepWifiOn.value = on
        syncPowerWifiLock(keepWifi = on)
    }

    fun setAndroidHandoffEnabled(on: Boolean) {
        prefs.androidHandoffEnabled = on
        androidHandoffEnabled.value = on
        if (!on) {
            shutdownLocalHandoffSourceServer()
        }
    }

    fun setLocalHandoffReleaseEnabled(on: Boolean) {
        prefs.localHandoffReleaseEnabled = on
        localHandoffReleaseEnabled.value = on
        if (!on) {
            shutdownLocalHandoffSourceServer()
        }
    }

    fun shutdownLocalHandoffSourceServer() {
        val toClose = synchronized(handoffServerLock) {
            val current = activeLocalHandoffServer
            activeLocalHandoffServer = null
            current
        }
        toClose?.shutdown()
    }

    /**
     * Builds the non-PII [HandoffPayload] snapshot for Android 17 `onHandoffActivityDataRequested`.
     * When [includeLocalRelease] and [localHandoffReleaseEnabled] are both true and a session is
     * currently connected, starts (or reuses) a short-lived 60-second [LocalHandoffSourceServer]
     * advertising a single-use release nonce over NsdManager.
     */
    fun buildHandoffPayload(includeLocalRelease: Boolean = true): HandoffPayload? {
        if (!androidHandoffEnabled.value) return null
        val regionName = session.region.value?.name?.takeIf { it.isNotBlank() }
            ?: lastKnownRegionName?.takeIf { it.isNotBlank() }
        val pos = session.agentPosition.value
        val x = kotlin.math.round(pos?.x ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = kotlin.math.round(pos?.y ?: 128f).toInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = kotlin.math.round(pos?.z ?: 25f).toInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val gridKey = activeSessionGridKey.takeIf { it.isNotBlank() }
            ?: retainedGrid?.key
            ?: prefs.gridKey.takeIf { it.isNotBlank() }
        val token = if (includeLocalRelease &&
            localHandoffReleaseEnabled.value &&
            session.state.value == ConnectionState.CONNECTED
        ) {
            ensureLocalHandoffToken()
        } else {
            null
        }
        return HandoffPayload(
            tab = activeAppTab.value,
            moreScreen = activeMoreSubscreen.value,
            gridKey = gridKey,
            regionName = regionName,
            x = x,
            y = y,
            z = z,
            localServiceId = token?.serviceId,
            localNonce = token?.nonce,
        )
    }

    private fun ensureLocalHandoffToken() = synchronized(handoffServerLock) {
        val existing = activeLocalHandoffServer?.activeToken(minRemainingMs = 15_000L)
        if (existing != null) {
            existing
        } else {
            activeLocalHandoffServer?.shutdown()
            val server = LocalHandoffSourceServer(
                advertiser = AndroidNsdHandoffAdvertiser(app),
                onReleaseRequested = { logoutForHandoff() },
            )
            activeLocalHandoffServer = server
            runCatching { server.start() }.getOrElse {
                server.shutdown()
                if (activeLocalHandoffServer === server) {
                    activeLocalHandoffServer = null
                }
                null
            }
        }
    }

    /**
     * Restores navigation state and preloads login destination / local release token received from
     * an Android 17 Handoff launch intent.
     */
    fun handleIncomingHandoff(payload: HandoffPayload) {
        bugReporter.recordBreadcrumb(
            "handoff",
            "Received handoff intent (tab=${payload.tab}, hasRegion=${payload.regionName != null}, hasLocalToken=${payload.hasLocalReleaseToken})",
        )
        requestAppNavigation(
            tab = payload.tab,
            moreScreen = payload.moreScreen,
            clearMoreScreen = payload.moreScreen == null,
        )
        val destination = payload.toSlurlDestination()
        val connected = session.state.value != ConnectionState.DISCONNECTED
        if (!connected) {
            val matchedGrid = payload.gridKey?.takeIf { it.isNotBlank() }?.let { key ->
                val known = Grid.ALL.any { it.key == key } || customGrids.value.any { it.key == key }
                if (known) key else null
            }
            if (matchedGrid != null) {
                retainedGrid = null
                selectActiveGrid(matchedGrid)
            }
            if (destination != null) {
                prefs.startLocation = destination.toStartLocationUri()
                pendingLoginDestination.value = destination
            }
            _pendingHandoffSession.value = PendingHandoffSession(
                tab = payload.tab,
                moreScreen = payload.moreScreen,
                gridKey = matchedGrid ?: payload.gridKey,
                regionName = destination?.region,
                localServiceId = payload.localServiceId,
                localNonce = payload.localNonce,
            )
        } else if (destination != null) {
            val currentRegion = session.region.value?.name
            if (currentRegion == null || !currentRegion.equals(destination.region, ignoreCase = true)) {
                pendingTeleportPrompt.value = destination
            }
        }
    }

    fun setCellularDataSaverMode(mode: CellularDataSaverMode) {
        prefs.cellularDataSaverModeKey = mode.key
        cellularDataSaverMode.value = mode
        syncCellularDataSaverRuntime()
    }

    fun setCellularDataSaverPreset(preset: CellularDataSaverPreset) {
        prefs.cellularDataSaverPresetKey = preset.key
        cellularDataSaverPreset.value = preset
        syncCellularDataSaverRuntime()
    }

    fun setCellularDataBudgetMb(budgetMb: Int) {
        val clamped = CellularDataSaverPolicy.clampBudgetMb(budgetMb)
        prefs.cellularDataBudgetMb = clamped
        cellularDataBudgetMb.value = clamped
        _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
            meteredSessionBytes = meteredTrafficTracker.meteredSessionBytes.value,
            budgetMb = clamped,
        )
    }

    /** Samples Android UID [TrafficStats] counters on demand (e.g. when Settings opens). */
    fun refreshMeteredTrafficSample() {
        val bytes = meteredTrafficTracker.sample(isMeteredNow = networkMonitor.isMetered.value)
        _cellularBudgetWarningActive.value = CellularDataSaverPolicy.isBudgetExceeded(
            meteredSessionBytes = bytes,
            budgetMb = cellularDataBudgetMb.value,
        )
    }

    /** Resets the per-session metered MB counter and clears any active budget warning. */
    fun resetMeteredSessionTraffic() {
        meteredTrafficTracker.resetSession(isMeteredNow = networkMonitor.isMetered.value)
        _cellularBudgetWarningActive.value = false
    }
    fun setNotifyPrivateIm(on: Boolean) {
        prefs.notifyPrivateIm = on
        notifyPrivateIm.value = on
    }
    fun setNotifyVipFriendIm(on: Boolean) {
        prefs.notifyVipFriendIm = on
        notifyVipFriendIm.value = on
    }
    fun setNotifyGroupChat(on: Boolean) {
        prefs.notifyGroupChat = on
        notifyGroupChat.value = on
    }
    fun setNotifyLocalChat(on: Boolean) {
        prefs.notifyLocalChat = on
        notifyLocalChat.value = on
    }
    fun setNotifyInventoryOffers(on: Boolean) {
        prefs.notifyInventoryOffers = on
        notifyInventoryOffers.value = on
    }
    fun setNotifyWorldAlerts(on: Boolean) {
        prefs.notifyWorldAlerts = on
        notifyWorldAlerts.value = on
    }
    fun setNotifyRadarAlerts(on: Boolean) {
        prefs.notifyRadarAlerts = on
        notifyRadarAlerts.value = on
    }
    fun setNotifyMcpApprovals(on: Boolean) {
        prefs.notifyMcpApprovals = on
        notifyMcpApprovals.value = on
    }
    fun setNotifyEventReminders(on: Boolean) {
        prefs.notifyEventReminders = on
        notifyEventReminders.value = on
    }
    fun setRadarAlertChatRange(on: Boolean) {
        prefs.radarAlertChatRange = on
        radarAlertChatRange.value = on
    }
    fun setRadarAlertDrawDistance(on: Boolean) {
        prefs.radarAlertDrawDistance = on
        radarAlertDrawDistance.value = on
    }
    fun setRadarAlertRegion(on: Boolean) {
        prefs.radarAlertRegion = on
        radarAlertRegion.value = on
    }
    fun setRadarAlertLocalChat(on: Boolean) {
        prefs.radarAlertLocalChat = on
        radarAlertLocalChat.value = on
    }
    fun setRadarAlertToast(on: Boolean) {
        prefs.radarAlertToast = on
        radarAlertToast.value = on
    }
    fun setRadarAlertSound(on: Boolean) {
        prefs.radarAlertSound = on
        radarAlertSound.value = on
    }
    fun setFriendPresenceToast(on: Boolean) {
        prefs.friendPresenceToast = on
        friendPresenceToast.value = on
    }
    fun setFriendPresenceLocalChat(on: Boolean) {
        prefs.friendPresenceLocalChat = on
        friendPresenceLocalChat.value = on
    }
    fun setFriendPresenceSound(on: Boolean) {
        prefs.friendPresenceSound = on
        friendPresenceSound.value = on
    }
    fun setNotifyIncomingVoiceCalls(on: Boolean) {
        prefs.notifyIncomingVoiceCalls = on
        notifyIncomingVoiceCalls.value = on
    }
    fun setNotifyMissedVoiceCalls(on: Boolean) {
        prefs.notifyMissedVoiceCalls = on
        notifyMissedVoiceCalls.value = on
    }
    fun setNotifyAppUpdates(on: Boolean) {
        prefs.notifyAppUpdates = on
        notifyAppUpdates.value = on
    }
    fun setNotifyChatBubbles(on: Boolean) {
        prefs.notifyChatBubbles = on
        notifyChatBubbles.value = on
    }
    fun setKeywordAlertsEnabled(enabled: Boolean) {
        prefs.keywordAlertsEnabled = enabled
        keywordAlertConfig.update { it.copy(enabled = enabled) }
    }
    fun setKeywordAlertsList(rawKeywords: String) {
        prefs.keywordAlertsList = rawKeywords
        keywordAlertConfig.update { it.copy(rawKeywords = rawKeywords) }
    }
    fun setKeywordAlertsIncludeAvatarName(include: Boolean) {
        prefs.keywordAlertsIncludeAvatarName = include
        keywordAlertConfig.update { it.copy(includeAvatarName = include) }
    }
    fun setKeywordAlertsWholeWords(wholeWords: Boolean) {
        prefs.keywordAlertsWholeWords = wholeWords
        keywordAlertConfig.update { it.copy(wholeWordsOnly = wholeWords) }
    }
    fun setKeywordAlertsWatchLocal(watch: Boolean) {
        prefs.keywordAlertsWatchLocal = watch
        keywordAlertConfig.update { it.copy(watchLocalChat = watch) }
    }
    fun setKeywordAlertsWatchPrivateIm(watch: Boolean) {
        prefs.keywordAlertsWatchPrivateIm = watch
        keywordAlertConfig.update { it.copy(watchPrivateIm = watch) }
    }
    fun setKeywordAlertsWatchGroup(watch: Boolean) {
        prefs.keywordAlertsWatchGroup = watch
        keywordAlertConfig.update { it.copy(watchGroupChat = watch) }
    }
    fun setKeywordAlertsHighlightStyle(style: KeywordHighlightStyle) {
        prefs.keywordAlertsHighlightStyle = style
        keywordAlertConfig.update { it.copy(highlightStyle = style) }
    }
    fun setAutoSendDictatedChat(on: Boolean) {
        prefs.autoSendDictatedChat = on
        autoSendDictatedChat.value = on
    }

    fun setPlayTypingAnimation(on: Boolean) {
        prefs.playTypingAnimation = on
        playTypingAnimation.value = on
        syncTypingSettingsToSession()
    }

    fun setSendLocalTypingIndicators(on: Boolean) {
        prefs.sendLocalTypingIndicators = on
        sendLocalTypingIndicators.value = on
        syncTypingSettingsToSession()
    }

    fun setSendImTypingIndicators(on: Boolean) {
        prefs.sendImTypingIndicators = on
        sendImTypingIndicators.value = on
        syncTypingSettingsToSession()
    }

    fun syncTypingSettingsToSession() {
        session.updateTypingSettings(
            playTypingAnimation = playTypingAnimation.value,
            sendLocalTypingIndicators = sendLocalTypingIndicators.value,
            sendImTypingIndicators = sendImTypingIndicators.value,
        )
    }

    fun setChatBarCommandLineEnabled(on: Boolean) {
        prefs.chatBarCommandLineEnabled = on
        chatBarCommandLineEnabled.value = on
    }

    fun setChatAllowMuPose(on: Boolean) {
        prefs.chatAllowMuPose = on
        chatAllowMuPose.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setChatAutoCloseOoc(on: Boolean) {
        prefs.chatAutoCloseOoc = on
        chatAutoCloseOoc.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setChatAutoSplitLongMessages(on: Boolean) {
        prefs.chatAutoSplitLongMessages = on
        chatAutoSplitLongMessages.value = on
        syncChatOutboundOptionsToSession()
    }

    fun setRoleplayOocMode(enabled: Boolean) {
        roleplayController.setOocMode(enabled)
    }

    fun setRoleplayOocStyle(style: OocBracketStyle) {
        roleplayController.setOocStyle(style)
    }

    fun setLocalChatRange(range: LocalChatRange) {
        roleplayController.setLocalChatRange(range)
    }

    private fun resolveRoleplayAvatarId(): UUID? = session.selfId?.takeUnless { it == Messages.NULL_UUID }

    fun loadRoleplayPersonasForAvatar(avatarId: UUID) {
        roleplayController.loadPersonasForAvatar(avatarId)
    }

    fun saveRoleplayPersona(persona: RoleplayPersona) {
        roleplayController.savePersona(persona)
    }

    fun deleteRoleplayPersona(personaId: String) {
        roleplayController.deletePersona(personaId)
    }

    fun activateRoleplayPersona(persona: RoleplayPersona) {
        val _ = roleplayController.activatePersona(persona)
    }

    fun syncChatOutboundOptionsToSession() {
        session.updateChatOutboundOptions(
            ChatOutboundOptions(
                allowMuPose = chatAllowMuPose.value,
                autoCloseOoc = chatAutoCloseOoc.value,
                autoSplitLongMessages = chatAutoSplitLongMessages.value,
                wrapOutgoingOoc = roleplayOocMode.value,
                oocBracketStyle = roleplayOocStyle.value,
            ),
        )
    }

    fun setChatAutoReplaceEnabled(on: Boolean) {
        prefs.chatAutoReplaceEnabled = on
        chatAutoReplaceEnabled.value = on
    }

    fun setChatAutoReplaceLists(lists: List<AutoReplaceList>) {
        prefs.saveChatAutoReplaceLists(lists)
        chatAutoReplaceLists.value = lists
    }

    fun recordRecentEmoji(shortcode: String) {
        val canonical = EmojiDictionary.findByShortcode(shortcode)?.shortcode ?: return
        val updated = buildList(Prefs.MAX_RECENT_EMOJIS) {
            add(canonical)
            for (existing in recentEmojiShortcodes.value) {
                if (existing != canonical && size < Prefs.MAX_RECENT_EMOJIS) {
                    add(existing)
                }
            }
        }
        prefs.saveChatRecentEmojis(updated)
        recentEmojiShortcodes.value = updated
    }

    fun addAutoReplaceList(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return false
        val current = chatAutoReplaceLists.value
        if (current.any { it.name.equals(trimmed, ignoreCase = true) }) return false
        setChatAutoReplaceLists(current + AutoReplaceList(name = trimmed, entries = emptyMap()))
        return true
    }

    fun deleteAutoReplaceList(name: String) {
        val updated = chatAutoReplaceLists.value.filterNot { it.name == name }
        setChatAutoReplaceLists(updated)
    }

    fun moveAutoReplaceList(index: Int, delta: Int) {
        val current = chatAutoReplaceLists.value
        val target = index + delta
        if (index !in current.indices || target !in current.indices || index == target) return
        val mutable = current.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        setChatAutoReplaceLists(mutable)
    }

    fun upsertAutoReplaceEntry(
        listName: String,
        originalKeyword: String?,
        keyword: String,
        replacement: String,
    ) {
        val cleanKeyword = keyword.trim()
        if (cleanKeyword.isEmpty()) return
        val updated = chatAutoReplaceLists.value.map { list ->
            if (list.name != listName) {
                list
            } else {
                val mutable = LinkedHashMap<String, String>(list.entries.size + 1)
                var replacedInPlace = false
                for ((k, v) in list.entries) {
                    if (originalKeyword != null && k == originalKeyword) {
                        mutable[cleanKeyword] = replacement
                        replacedInPlace = true
                    } else if (k != cleanKeyword) {
                        mutable[k] = v
                    }
                }
                if (!replacedInPlace) {
                    mutable[cleanKeyword] = replacement
                }
                list.copy(entries = mutable)
            }
        }
        setChatAutoReplaceLists(updated)
    }

    fun deleteAutoReplaceEntry(listName: String, keyword: String) {
        val updated = chatAutoReplaceLists.value.map { list ->
            if (list.name != listName) {
                list
            } else {
                val mutable = LinkedHashMap(list.entries)
                val _ = mutable.remove(keyword)
                list.copy(entries = mutable)
            }
        }
        setChatAutoReplaceLists(updated)
    }

    fun importAutoReplaceLists(imported: List<AutoReplaceList>) {
        if (imported.isEmpty()) return
        val merged = chatAutoReplaceLists.value.toMutableList()
        for (incoming in imported) {
            val existingIdx = merged.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
            if (existingIdx >= 0) {
                val existing = merged[existingIdx]
                val combinedEntries = LinkedHashMap(existing.entries)
                combinedEntries.putAll(incoming.entries)
                merged[existingIdx] = existing.copy(entries = combinedEntries)
            } else {
                merged.add(incoming)
            }
        }
        setChatAutoReplaceLists(merged)
    }

    fun nextToneRequestSeq(channelKey: String): Long = synchronized(toneRotationLock) {
        val next = (toneRequestSeq[channelKey] ?: 0L) + 1L
        val _ = toneRequestSeq.put(channelKey, next)
        next
    }

    fun isLatestToneRequest(channelKey: String, seq: Long): Boolean = synchronized(toneRotationLock) {
        toneRequestSeq[channelKey] == seq
    }

    fun advanceAllToneRequestSeqs() {
        synchronized(toneRotationLock) {
            for (channel in BackgroundNotificationChannel.entries) {
                val key = channel.channelId
                val _ = toneRequestSeq.put(key, (toneRequestSeq[key] ?: 0L) + 1L)
            }
            for (
            key in listOf(
                Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID,
                Prefs.APP_UPDATES_TONE_CHANNEL_ID,
            )
            ) {
                val _ = toneRequestSeq.put(key, (toneRequestSeq[key] ?: 0L) + 1L)
            }
        }
    }

    fun <T> withToneRotationLock(block: () -> T): T = synchronized(toneRotationLock, block)

    fun enqueueToneRotation(
        channelKey: String,
        block: suspend () -> Unit,
    ) {
        val _ = synchronized(toneRotationLock) {
            val previous = toneRotationJobs[channelKey]
            val job = scope.launch(toneRotationDispatcher) {
                previous?.join()
                block()
            }
            val _ = toneRotationJobs.put(channelKey, job)
            val _ = job.invokeOnCompletion {
                synchronized(toneRotationLock) {
                    if (toneRotationJobs[channelKey] === job) {
                        val _ = toneRotationJobs.remove(channelKey)
                    }
                }
            }
            job
        }
    }

    suspend fun awaitPendingToneRotations() {
        while (true) {
            val snapshot = synchronized(toneRotationLock) { toneRotationJobs.values.toList() }
            if (snapshot.isEmpty()) return
            for (job in snapshot) {
                job.join()
            }
        }
    }

    fun queryVersionedChannelCanBypassDnd(versionedChannelId: String): Boolean = NotificationChannelRotationCoordinator.priorChannelCanBypassDnd(
        context = app,
        versionedChannelId = versionedChannelId,
    )

    internal fun recordDndOverrideLostChannelIds(newlyLostChannelIds: Set<String>) {
        if (newlyLostChannelIds.isEmpty()) return
        synchronized(toneRotationLock) {
            val merged = NotificationChannelRotationCoordinator.mergeDndOverrideLostChannelIds(
                prefs = prefs,
                newlyLostChannelIds = newlyLostChannelIds,
            )
            dndOverrideLostChannelIds.value = merged
        }
    }

    /**
     * Returns whether the active OS `NotificationChannel` for [channel] currently has Android's
     * Override Do Not Disturb enabled (`NotificationChannel.canBypassDnd()`).
     */
    fun activeChannelCanBypassDnd(channel: BackgroundNotificationChannel): Boolean {
        val revision = (
            notificationChannelRevisions.value[channel]
                ?: prefs.notificationChannelRevision(channel.channelId)
            ).coerceAtLeast(1)
        return queryVersionedChannelCanBypassDnd(channel.versionedChannelId(revision))
    }

    /** Returns whether the active incoming voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    fun activeIncomingVoiceCallChannelCanBypassDnd(): Boolean {
        val revision = incomingVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        return queryVersionedChannelCanBypassDnd(VoiceCallNotifications.incomingCallChannelId(revision)) ||
            queryVersionedChannelCanBypassDnd(
                VoiceCallNotifications.incomingCallChannelId(revision, isVipCaller = true),
            )
    }

    /** Returns whether the active VIP incoming voice call OS channel currently bypasses Do Not Disturb. */
    fun activeVipIncomingVoiceCallChannelCanBypassDnd(): Boolean {
        val revision = incomingVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
        return queryVersionedChannelCanBypassDnd(
            VoiceCallNotifications.incomingCallChannelId(revision, isVipCaller = true),
        )
    }

    /** Returns whether the active missed voice call OS channel (standard or VIP) currently bypasses Do Not Disturb. */
    fun activeMissedVoiceCallChannelCanBypassDnd(): Boolean {
        val revision = missedVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        return queryVersionedChannelCanBypassDnd(VoiceCallNotifications.missedCallChannelId(revision)) ||
            queryVersionedChannelCanBypassDnd(
                VoiceCallNotifications.missedCallChannelId(revision, isVipCaller = true),
            )
    }

    /** Returns whether the active VIP missed voice call OS channel currently bypasses Do Not Disturb. */
    fun activeVipMissedVoiceCallChannelCanBypassDnd(): Boolean {
        val revision = missedVoiceCallChannelRevision.value
            .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
        return queryVersionedChannelCanBypassDnd(
            VoiceCallNotifications.missedCallChannelId(revision, isVipCaller = true),
        )
    }

    /** Returns whether the active app updates OS channel currently bypasses Do Not Disturb. */
    fun activeAppUpdatesChannelCanBypassDnd(): Boolean {
        val revision = appUpdatesChannelRevision.value
            .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
        return queryVersionedChannelCanBypassDnd(UpdateNotifications.channelId(revision))
    }

    /** Returns whether the active OS channel for logical [channelKey] currently bypasses Do Not Disturb. */
    fun activeChannelKeyCanBypassDnd(channelKey: String): Boolean = when (channelKey) {
        Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> activeIncomingVoiceCallChannelCanBypassDnd()

        Prefs.VIP_INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> activeVipIncomingVoiceCallChannelCanBypassDnd()

        Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> activeMissedVoiceCallChannelCanBypassDnd()

        Prefs.VIP_MISSED_VOICE_CALL_TONE_CHANNEL_ID -> activeVipMissedVoiceCallChannelCanBypassDnd()

        Prefs.APP_UPDATES_TONE_CHANNEL_ID -> activeAppUpdatesChannelCanBypassDnd()

        else ->
            BackgroundNotificationChannel.entries
                .firstOrNull { it.channelId == channelKey }
                ?.let(::activeChannelCanBypassDnd)
                ?: false
    }

    private fun activeSpecificChannelKeyCanBypassDnd(channelKey: String): Boolean = when (channelKey) {
        Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID -> {
            val revision = incomingVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            queryVersionedChannelCanBypassDnd(VoiceCallNotifications.incomingCallChannelId(revision))
        }

        Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID -> {
            val revision = missedVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            queryVersionedChannelCanBypassDnd(VoiceCallNotifications.missedCallChannelId(revision))
        }

        else -> activeChannelKeyCanBypassDnd(channelKey)
    }

    /** Reloads persisted DND-override-lost channels and clears any whose OS override was re-enabled. */
    fun refreshDndOverrideLostChannels() {
        val initialPersisted = synchronized(toneRotationLock) { prefs.dndOverrideLostChannelIds() }
        if (initialPersisted.isEmpty()) {
            synchronized(toneRotationLock) {
                dndOverrideLostChannelIds.value = emptySet()
            }
            return
        }
        val reEnabled = initialPersisted.filterTo(LinkedHashSet()) { channelKey ->
            activeSpecificChannelKeyCanBypassDnd(channelKey)
        }
        synchronized(toneRotationLock) {
            val currentPersisted = prefs.dndOverrideLostChannelIds()
            val remaining = if (reEnabled.isEmpty()) {
                currentPersisted
            } else {
                currentPersisted.filterNotTo(LinkedHashSet()) { it in reEnabled }
            }
            if (remaining != currentPersisted) {
                prefs.setDndOverrideLostChannelIds(remaining)
            }
            dndOverrideLostChannelIds.value = remaining
        }
    }

    /** Dismisses the persisted Do Not Disturb override re-enable prompt. */
    fun dismissDndOverrideLostNotice() {
        synchronized(toneRotationLock) {
            prefs.setDndOverrideLostChannelIds(emptySet())
            dndOverrideLostChannelIds.value = emptySet()
        }
    }

    /**
     * Updates UI state immediately for [channel] and asynchronously persists [toneUri], increments
     * its Android notification channel revision counter, creates the new versioned channel
     * preserving OS customizations, and deletes the prior channel ID on [Dispatchers.IO] in strict
     * per-channel order. Returns early without rotating when the normalized tone matches the
     * currently active tone and the OS channel sound has not been overridden.
     */
    fun setNotificationTone(channel: BackgroundNotificationChannel, toneUri: String?) {
        val channelKey = channel.channelId
        val seq = nextToneRequestSeq(channelKey)
        val optimisticUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
        )
        notificationToneUris.update { it + (channel to optimisticUri) }
        enqueueToneRotation(channelKey) {
            val defaultNotificationUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)?.toString()
            }.getOrNull()
            val cleanUri = normalizeNotificationToneUri(
                toneUri = toneUri,
                systemDefaultUri = defaultNotificationUri,
            )
            val currentUri = normalizeNotificationToneUri(
                toneUri = prefs.notificationToneUri(channel.channelId),
                systemDefaultUri = defaultNotificationUri,
            )
            val previousRevision = (
                notificationChannelRevisions.value[channel]
                    ?: prefs.notificationChannelRevision(channel.channelId)
                ).coerceAtLeast(1)
            if (
                cleanUri == currentUri &&
                backgroundNotifications.currentChannelSoundMatches(
                    channel = channel,
                    revision = previousRevision,
                    expectedToneUri = cleanUri,
                )
            ) {
                if (isLatestToneRequest(channelKey, seq)) {
                    notificationToneUris.update { it + (channel to cleanUri) }
                }
                return@enqueueToneRotation
            }
            synchronized(toneRotationLock) {
                if (toneRequestSeq[channelKey] == seq) {
                    prefs.setNotificationToneUri(channel.channelId, cleanUri)
                    notificationToneUris.update { it + (channel to cleanUri) }
                }
            }
            val result = NotificationChannelRotationCoordinator.rotateBackgroundChannel(
                context = app,
                prefs = prefs,
                channel = channel,
                previousRevision = previousRevision,
                toneUri = cleanUri,
                rotateChannel = backgroundNotifications::rotateChannelTone,
                onDndOverrideLost = ::recordDndOverrideLostChannelIds,
            )
            notificationChannelRevisions.update { it + (channel to result.newRevision) }
        }
    }

    /**
     * Updates incoming voice call ringtone UI state immediately and asynchronously persists
     * [toneUri], increments the device-local incoming call channel revision counter, creates the
     * new `voice_incoming_call_v<revision>` channel with `USAGE_NOTIFICATION_RINGTONE`, and
     * deletes the superseded channel ID on [Dispatchers.IO] in strict revision order.
     */
    fun setIncomingVoiceCallRingtone(toneUri: String?) {
        val channelKey = Prefs.INCOMING_VOICE_CALL_TONE_CHANNEL_ID
        val seq = nextToneRequestSeq(channelKey)
        val optimisticUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = android.provider.Settings.System.DEFAULT_RINGTONE_URI?.toString(),
        )
        incomingVoiceCallRingtoneUri.value = optimisticUri
        enqueueToneRotation(channelKey) {
            val defaultRingtoneUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_RINGTONE)?.toString()
            }.getOrNull()
            val cleanUri = normalizeNotificationToneUri(
                toneUri = toneUri,
                systemDefaultUri = defaultRingtoneUri,
            )
            val currentUri = normalizeNotificationToneUri(
                toneUri = prefs.incomingVoiceCallRingtoneUri,
                systemDefaultUri = defaultRingtoneUri,
            )
            val previousRevision = incomingVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_INCOMING_CALL_CHANNEL_REVISION)
            if (
                cleanUri == currentUri &&
                VoiceCallNotifications.currentIncomingCallChannelSoundMatches(
                    context = app,
                    revision = previousRevision,
                    expectedToneUri = cleanUri,
                )
            ) {
                if (isLatestToneRequest(channelKey, seq)) {
                    incomingVoiceCallRingtoneUri.value = cleanUri
                }
                return@enqueueToneRotation
            }
            synchronized(toneRotationLock) {
                if (toneRequestSeq[channelKey] == seq) {
                    prefs.incomingVoiceCallRingtoneUri = cleanUri
                    incomingVoiceCallRingtoneUri.value = cleanUri
                }
            }
            val result = NotificationChannelRotationCoordinator.rotateIncomingVoiceCallChannel(
                context = app,
                prefs = prefs,
                previousRevision = previousRevision,
                toneUri = cleanUri,
                onDndOverrideLost = ::recordDndOverrideLostChannelIds,
            )
            incomingVoiceCallChannelRevision.value = result.newRevision
        }
    }

    /**
     * Updates missed voice call tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local missed call channel revision counter, creates the new
     * `voice_missed_call_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the
     * superseded channel ID on [Dispatchers.IO] in strict revision order.
     */
    fun setMissedVoiceCallTone(toneUri: String?) {
        val channelKey = Prefs.MISSED_VOICE_CALL_TONE_CHANNEL_ID
        val seq = nextToneRequestSeq(channelKey)
        val optimisticUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
        )
        missedVoiceCallToneUri.value = optimisticUri
        enqueueToneRotation(channelKey) {
            val defaultNotificationUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)?.toString()
            }.getOrNull()
            val cleanUri = normalizeNotificationToneUri(
                toneUri = toneUri,
                systemDefaultUri = defaultNotificationUri,
            )
            val currentUri = normalizeNotificationToneUri(
                toneUri = prefs.missedVoiceCallToneUri,
                systemDefaultUri = defaultNotificationUri,
            )
            val previousRevision = missedVoiceCallChannelRevision.value
                .coerceAtLeast(VoiceCallNotifications.DEFAULT_MISSED_CALL_CHANNEL_REVISION)
            if (
                cleanUri == currentUri &&
                VoiceCallNotifications.currentMissedCallChannelSoundMatches(
                    context = app,
                    revision = previousRevision,
                    expectedToneUri = cleanUri,
                )
            ) {
                if (isLatestToneRequest(channelKey, seq)) {
                    missedVoiceCallToneUri.value = cleanUri
                }
                return@enqueueToneRotation
            }
            synchronized(toneRotationLock) {
                if (toneRequestSeq[channelKey] == seq) {
                    prefs.missedVoiceCallToneUri = cleanUri
                    missedVoiceCallToneUri.value = cleanUri
                }
            }
            val result = NotificationChannelRotationCoordinator.rotateMissedVoiceCallChannel(
                context = app,
                prefs = prefs,
                previousRevision = previousRevision,
                toneUri = cleanUri,
                onDndOverrideLost = ::recordDndOverrideLostChannelIds,
            )
            missedVoiceCallChannelRevision.value = result.newRevision
        }
    }

    /**
     * Updates app updates tone UI state immediately and asynchronously persists [toneUri],
     * increments the device-local app updates channel revision counter, creates the new
     * `app_updates_v<revision>` channel with `USAGE_NOTIFICATION`, and deletes the superseded
     * channel ID on [Dispatchers.IO] in strict revision order.
     */
    fun setAppUpdatesTone(toneUri: String?) {
        val channelKey = Prefs.APP_UPDATES_TONE_CHANNEL_ID
        val seq = nextToneRequestSeq(channelKey)
        val optimisticUri = normalizeNotificationToneUri(
            toneUri = toneUri,
            systemDefaultUri = android.provider.Settings.System.DEFAULT_NOTIFICATION_URI?.toString(),
        )
        appUpdatesToneUri.value = optimisticUri
        enqueueToneRotation(channelKey) {
            val defaultNotificationUri = runCatching {
                android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_NOTIFICATION)?.toString()
            }.getOrNull()
            val cleanUri = normalizeNotificationToneUri(
                toneUri = toneUri,
                systemDefaultUri = defaultNotificationUri,
            )
            val currentUri = normalizeNotificationToneUri(
                toneUri = prefs.appUpdatesToneUri,
                systemDefaultUri = defaultNotificationUri,
            )
            val previousRevision = appUpdatesChannelRevision.value
                .coerceAtLeast(UpdateNotifications.DEFAULT_CHANNEL_REVISION)
            if (
                cleanUri == currentUri &&
                UpdateNotifications.currentChannelSoundMatches(
                    context = app,
                    revision = previousRevision,
                    expectedToneUri = cleanUri,
                )
            ) {
                if (isLatestToneRequest(channelKey, seq)) {
                    appUpdatesToneUri.value = cleanUri
                }
                return@enqueueToneRotation
            }
            synchronized(toneRotationLock) {
                if (toneRequestSeq[channelKey] == seq) {
                    prefs.appUpdatesToneUri = cleanUri
                    appUpdatesToneUri.value = cleanUri
                }
            }
            val result = NotificationChannelRotationCoordinator.rotateAppUpdatesChannel(
                context = app,
                prefs = prefs,
                previousRevision = previousRevision,
                toneUri = cleanUri,
                onDndOverrideLost = ::recordDndOverrideLostChannelIds,
            )
            appUpdatesChannelRevision.value = result.newRevision
        }
    }

    fun setAuroraGodRaysEnabled(enabled: Boolean) {
        prefs.auroraGodRaysEnabled = enabled
        auroraSettings.update { it.copy(godRaysEnabled = enabled).normalized() }
    }

    fun setAuroraGodRaysIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        prefs.auroraGodRaysIntensity = clamped
        auroraSettings.update { it.copy(godRaysIntensity = clamped).normalized() }
    }

    fun setAuroraSkyEnabled(enabled: Boolean) = auroraWeatherController.setAuroraSkyEnabled(enabled)

    fun setAuroraSkyIntensity(intensity: Float) = auroraWeatherController.setAuroraSkyIntensity(intensity)

    // ---- Aurora Dynamic Weather & Cinematic Look Studio (delegated to ViewerHostAuroraWeatherController) ----
    fun setWeatherPreset(preset: WeatherPreset) = auroraWeatherController.setWeatherPreset(preset)

    fun updateWeatherSettings(next: WeatherSettings) = auroraWeatherController.updateWeatherSettings(next)

    val pendingEepEditorSettingsItem = MutableStateFlow<InventoryItem?>(null)
    val pendingOpenEepEditor = MutableStateFlow(false)
    val pendingOpenLinkManager = MutableStateFlow<LinkManagerLaunchRequest?>(null)

    fun openLinkManagerBrokenLinks(scope: BrokenLinkScope = BrokenLinkScope.MY_OUTFITS) {
        pendingOpenLinkManager.value = LinkManagerLaunchRequest(
            initialTab = LinkManagerTab.BROKEN_LINKS,
            source = null,
            initialBrokenScope = scope,
        )
    }

    fun consumePendingOpenLinkManager(): LinkManagerLaunchRequest? {
        val current = pendingOpenLinkManager.value
        if (current != null) {
            pendingOpenLinkManager.value = null
        }
        return current
    }

    fun openEepEditorWithSettingsItem(item: InventoryItem) = auroraWeatherController.openEepEditorWithSettingsItem(item)

    fun consumePendingEepEditorSettingsItem(): InventoryItem? = auroraWeatherController.consumePendingEepEditorSettingsItem()

    fun consumePendingOpenEepEditor(): Boolean = auroraWeatherController.consumePendingOpenEepEditor()

    fun setPhototoolsSkyPreset(
        preset: String,
        azimuthDeg: Float? = null,
        elevationDeg: Float? = null,
        activeAssetId: UUID? = null,
    ) = auroraWeatherController.setPhototoolsSkyPreset(
        preset = preset,
        azimuthDeg = azimuthDeg,
        elevationDeg = elevationDeg,
        activeAssetId = activeAssetId,
    )

    /**
     * Fetches and applies an inventory EEP Settings item locally, updating [phototoolsSkyState]
     * with the active preset name, sun orientation, and [activeAssetId] so Phototools and Quick
     * Prefs highlight the applied inventory environment.
     */
    suspend fun applyInventorySettingsLocally(item: InventoryItem): ParsedEnvironmentSettings? = auroraWeatherController.applyInventorySettingsLocally(item)

    /** Clears any local EEP override and resets [phototoolsSkyState] to `"Region"` when RLVa permits. */
    fun useSharedEnvironment() = auroraWeatherController.useSharedEnvironment()

    fun updateCinematicLook(next: CinematicLookSettings) = auroraWeatherController.updateCinematicLook(next)

    fun resetCinematicLook() = auroraWeatherController.resetCinematicLook()

    fun saveCurrentLookPreset(name: String) = auroraWeatherController.saveCurrentLookPreset(name)

    fun applySavedLookPreset(preset: SavedLookPreset) = auroraWeatherController.applySavedLookPreset(preset)

    fun deleteSavedLookPreset(id: String) = auroraWeatherController.deleteSavedLookPreset(id)

    // ---- Black Dragon–Inspired Avatar Poser Studio (delegated to ViewerHostAvatarPoserController) ----
    val canUndoAvatarPose: StateFlow<Boolean>
        get() = avatarPoserController.canUndo

    val canRedoAvatarPose: StateFlow<Boolean>
        get() = avatarPoserController.canRedo

    fun setAvatarPoserEnabled(enabled: Boolean) = avatarPoserController.setAvatarPoserEnabled(enabled)

    fun setAvatarPoserMirror(mirror: Boolean) = avatarPoserController.setAvatarPoserMirror(mirror)

    fun setAvatarPoseBone(boneName: String, rotation: BoneRotationDeg) = avatarPoserController.setAvatarPoseBone(boneName, rotation)

    fun setAvatarPoseBonePosition(boneName: String, offset: BonePositionOffset) = avatarPoserController.setAvatarPoseBonePosition(boneName, offset)

    fun selectPoserTargetAvatar(avatarId: UUID?) = avatarPoserController.selectTargetAvatar(avatarId)

    fun setAvatarSpatialOffset(
        offset: AvatarSpatialOffset,
        avatarId: UUID? = null,
    ) = avatarPoserController.setAvatarSpatialOffset(offset, avatarId)

    fun nudgeAvatarSpatialOffset(
        deltaX: Float = 0f,
        deltaY: Float = 0f,
        deltaZ: Float = 0f,
        deltaYawDeg: Float = 0f,
        avatarId: UUID? = null,
    ) = avatarPoserController.nudgeAvatarSpatialOffset(deltaX, deltaY, deltaZ, deltaYawDeg, avatarId)

    fun facePoserTargetAvatar(
        sourcePos: Vec3,
        sourceBaseRot: Quat,
        targetPos: Vec3,
        avatarId: UUID? = null,
    ) = avatarPoserController.faceTargetAvatar(sourcePos, sourceBaseRot, targetPos, avatarId)

    fun matchPoserTargetHeight(
        sourcePos: Vec3,
        targetPos: Vec3,
        avatarId: UUID? = null,
    ) = avatarPoserController.matchTargetHeight(sourcePos, targetPos, avatarId)

    fun resetPoserTargetAvatar(avatarId: UUID? = null) = avatarPoserController.resetTargetAvatar(avatarId)

    fun resetAllPoserAvatars() = avatarPoserController.resetAllAvatars()

    fun restoreMultiAvatarPoseState(
        multiState: MultiAvatarPoseState,
        selfPose: AvatarPoseState,
    ) = avatarPoserController.restoreMultiAvatarPoseState(multiState, selfPose)

    fun saveCurrentGroupPosePreset(
        name: String,
        participantOrder: List<UUID>? = null,
    ): GroupPosePreset? = avatarPoserController.saveCurrentGroupPosePreset(name, participantOrder)

    fun applyGroupPosePreset(
        preset: GroupPosePreset,
        slotAssignments: List<UUID>,
    ) = avatarPoserController.applyGroupPosePreset(preset, slotAssignments)

    fun deleteCustomGroupPosePreset(id: String) = avatarPoserController.deleteCustomGroupPosePreset(id)

    fun commitAvatarPoseEdit() = avatarPoserController.commitAvatarPoseEdit()

    fun resetAvatarPoseBone(boneName: String) = avatarPoserController.resetAvatarPoseBone(boneName)

    fun applyPosePreset(preset: PosePreset) = avatarPoserController.applyPosePreset(preset)

    fun resetAvatarPose() = avatarPoserController.resetAvatarPose()

    fun restoreAvatarPose(state: AvatarPoseState) = avatarPoserController.restoreAvatarPose(state)

    fun undoAvatarPose(): Boolean = avatarPoserController.undoAvatarPose()

    fun redoAvatarPose(): Boolean = avatarPoserController.redoAvatarPose()

    fun saveCurrentPosePreset(name: String) = avatarPoserController.saveCurrentPosePreset(name)

    fun deleteCustomPosePreset(id: String) = avatarPoserController.deleteCustomPosePreset(id)

    fun compileCurrentPoseAnim(
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): CompiledPoseAnim = avatarPoserController.compileCurrentPoseAnim(options)

    fun applyCapturedPoseLandmarks(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        options: PoseRetargetOptions = PoseRetargetOptions(),
    ): PoseRetargetResult = avatarPoserController.applyCapturedPoseLandmarks(landmarks, options)

    fun applyCapturedFaceFrame(
        frame: FaceCaptureFrame,
        options: FaceRetargetOptions = FaceRetargetOptions(),
    ): FaceRetargetResult = avatarPoserController.applyCapturedFaceFrame(frame, options)

    fun addTimelineKeyframe(
        timeSec: Float? = null,
        label: String? = null,
    ): PoseTimelineKeyframe = avatarPoserController.addTimelineKeyframe(timeSec, label)

    fun duplicateSelectedTimelineKeyframe(
        offsetSec: Float = AvatarPoseTimelineState.DEFAULT_KEYFRAME_STEP_SEC,
    ): PoseTimelineKeyframe? = avatarPoserController.duplicateSelectedTimelineKeyframe(offsetSec)

    fun moveTimelineKeyframe(keyframeId: String, newTimeSec: Float) = avatarPoserController.moveTimelineKeyframe(keyframeId, newTimeSec)

    fun deleteTimelineKeyframe(keyframeId: String) = avatarPoserController.deleteTimelineKeyframe(keyframeId)

    fun selectTimelineKeyframe(keyframeId: String) = avatarPoserController.selectTimelineKeyframe(keyframeId)

    fun scrubTimeline(timeSec: Float) = avatarPoserController.scrubTimeline(timeSec)

    fun setTimelinePlaying(playing: Boolean) = avatarPoserController.setTimelinePlaying(playing)

    fun stepTimelinePlayback(deltaSec: Float) = avatarPoserController.stepTimelinePlayback(deltaSec)

    fun setTimelineLoopEnabled(enabled: Boolean) = avatarPoserController.setTimelineLoopEnabled(enabled)

    fun setTimelineSeamlessLoopBlend(enabled: Boolean) = avatarPoserController.setTimelineSeamlessLoopBlend(enabled)

    fun setTimelineLoopBounds(loopInSec: Float, loopOutSec: Float) = avatarPoserController.setTimelineLoopBounds(loopInSec, loopOutSec)

    fun clearTimeline() = avatarPoserController.clearTimeline()

    fun applyProcessedMocapClip(result: MocapProcessResult) = avatarPoserController.applyProcessedMocapClip(result)

    suspend fun requestPoseAnimationUploadQuote(
        name: String,
        description: String = "Created in Linkpoint Poser Studio",
    ): AssetUploadQuote = session.requestAnimationUploadQuote(
        name = name,
        description = description,
    )

    suspend fun uploadPoseAnimationAsset(
        name: String,
        animBytes: ByteArray,
        description: String = "Created in Linkpoint Poser Studio",
        quote: AssetUploadQuote,
    ): UploadedAssetResult = session.uploadAnimationAsset(
        name = name,
        animBytes = animBytes,
        description = description,
        quote = quote,
    )

    fun finishPublishedPoseUpload(
        assetId: UUID,
        playInWorld: Boolean,
    ) = avatarPoserController.completePublishedPoseUpload(
        assetId = assetId,
        playInWorld = playInWorld,
        onPlayAnimation = { id -> session.sendAnimations(listOf(id to true)) },
    )

    // ---- Floating 3D Mini-Map & Compass Waypoint Autopilot ----
    fun setMiniMapVisible(visible: Boolean) {
        prefs.miniMapVisible = visible
        miniMapState.update { it.copy(visible = visible) }
        _hudClusterVisibility.update { it.copy(showMiniMap = visible) }
        layoutPackController.setPanelVisible("map", visible)
    }

    fun cycleMiniMapZoom() {
        miniMapState.update { it.copy(zoom = it.zoom.next()) }
    }

    fun toggleMiniMapRotation() {
        miniMapState.update { it.copy(rotateWithCamera = !it.rotateWithCamera) }
    }

    fun panMiniMap(panOffsetX: Float, panOffsetY: Float) {
        if (!panOffsetX.isFinite() || !panOffsetY.isFinite()) return
        miniMapState.update { it.copy(panOffsetX = panOffsetX, panOffsetY = panOffsetY) }
    }

    fun recenterMiniMap() {
        miniMapState.update { it.copy(panOffsetX = 0f, panOffsetY = 0f) }
    }

    fun setMiniMapAutoCenter(enabled: Boolean) {
        prefs.miniMapAutoCenter = enabled
        miniMapState.update {
            if (enabled) {
                it.copy(autoCenter = true, panOffsetX = 0f, panOffsetY = 0f)
            } else {
                it.copy(autoCenter = false)
            }
        }
    }

    fun setMiniMapShowChatRings(enabled: Boolean) {
        prefs.miniMapShowChatRings = enabled
        miniMapState.update { it.copy(showChatRings = enabled) }
    }

    fun setMiniMapShowWhisperRing(enabled: Boolean) {
        prefs.miniMapShowWhisperRing = enabled
        miniMapState.update { it.copy(showWhisperRing = enabled) }
    }

    fun setMiniMapShowChatRing(enabled: Boolean) {
        prefs.miniMapShowChatRing = enabled
        miniMapState.update { it.copy(showChatRing = enabled) }
    }

    fun setMiniMapShowShoutRing(enabled: Boolean) {
        prefs.miniMapShowShoutRing = enabled
        miniMapState.update { it.copy(showShoutRing = enabled) }
    }

    fun setMiniMapShowObjects(enabled: Boolean) {
        prefs.miniMapShowObjects = enabled
        miniMapState.update { it.copy(showObjects = enabled) }
    }

    fun setMiniMapShowPropertyLines(enabled: Boolean) {
        prefs.miniMapShowPropertyLines = enabled
        miniMapState.update { it.copy(showPropertyLines = enabled) }
    }

    fun setMiniMapShowParcelsForSale(enabled: Boolean) {
        prefs.miniMapShowParcelsForSale = enabled
        miniMapState.update { it.copy(showParcelsForSale = enabled) }
    }

    fun startTrackingMiniMapAvatar(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        miniMapState.update { it.copy(trackedAvatarId = avatarId) }
        val sceneObj = session.scene.findByFullId(avatarId)
        miniMapTrackingBeaconOwned = true
        setActiveBeacon(
            WorldBeacon(
                label = displayLabel.ifBlank { "Resident" },
                position = position,
                localId = sceneObj?.localId,
            ),
        )
    }

    fun syncTrackedMiniMapAvatarBeacon(
        avatarId: UUID,
        displayLabel: String,
        position: Vec3,
    ) {
        if (miniMapState.value.trackedAvatarId != avatarId) return
        val sceneObj = session.scene.findByFullId(avatarId)
        miniMapTrackingBeaconOwned = true
        setActiveBeacon(
            WorldBeacon(
                label = displayLabel.ifBlank { "Resident" },
                position = position,
                localId = sceneObj?.localId,
            ),
        )
    }

    fun stopTrackingMiniMapAvatar() {
        miniMapState.update { it.copy(trackedAvatarId = null) }
        if (miniMapTrackingBeaconOwned) {
            miniMapTrackingBeaconOwned = false
            setActiveBeacon(null)
        }
    }

    fun startWalkToWaypoint(x: Float, y: Float, z: Float? = null, label: String? = null): Boolean {
        val reg = session.region.value
        val maxX = ((RegionInfo.sanitizeSizeMeters(reg?.regionSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS) - 1f).coerceAtLeast(1f)
        val maxY = ((RegionInfo.sanitizeSizeMeters(reg?.regionSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS) - 1f).coerceAtLeast(1f)
        val cx = x.coerceIn(1f, maxX)
        val cy = y.coerceIn(1f, maxY)
        val ok = session.startAutoPilotTo(cx, cy, z, label = label)
        if (ok && session.autoPilot.value !is AutoPilotState.Idle) {
            miniMapState.update { it.copy(activeWaypoint = WaypointTarget(cx, cy, z, label)) }
        } else {
            miniMapState.update { it.copy(activeWaypoint = null) }
        }
        return ok
    }

    fun stopWalkToWaypoint(reason: String = "Stopped") {
        session.stopAutoPilot(reason)
        miniMapState.update { it.copy(activeWaypoint = null) }
    }

    fun activeSpatialPinGridKey(): String {
        val current = activeGridCacheKey.value.trim()
        return if (current.isNotEmpty()) current else prefs.canonicalGridCacheKey(prefs.gridKey, prefs.loadCustomGrids())
    }

    fun activeScriptDialogAccountScope(): String = activeSpatialPinAccountScope()

    fun activeSpatialPinAccountScope(): String {
        resolveActiveAccountScopeOrNull()?.let { return it }
        val gridKey = prefs.gridKey.trim().ifEmpty { Grid.AGNI.key }
        val residentName = activeSessionResidentName.trim()
            .ifEmpty { session.selfName?.trim().orEmpty() }
            .ifEmpty { prefs.rememberedName.trim() }
            .ifEmpty { "Resident" }
        return prefs.canonicalAccountScope(gridKey, residentName, prefs.loadCustomGrids())
    }

    fun updateMiniMapRegionPins(pins: List<SpatialPin>) {
        val mapped = pins.map { pin ->
            MiniMapSpatialPin(
                id = pin.id,
                x = pin.x,
                y = pin.y,
                z = pin.z,
                title = pin.title,
                category = pin.category,
                colorArgb = pin.color.argb,
            )
        }
        miniMapState.update { current ->
            if (current.regionPins == mapped) current else current.copy(regionPins = mapped)
        }
    }

    fun confirmSpatialPinImport(
        accountScope: String = activeSpatialPinAccountScope(),
        gridKey: String = activeSpatialPinGridKey(),
    ): Int {
        val pending = pendingSpatialPinImport.value ?: return 0
        pendingSpatialPinImport.value = null
        val imported = spatialPinStore.importPins(
            accountScope = accountScope,
            entries = pending.pins,
            gridScope = gridKey,
        )
        return imported.size
    }

    fun dismissSpatialPinImport() {
        pendingSpatialPinImport.value = null
    }

    fun requestCameraPreset(presetKey: String) {
        pendingCameraPreset.value = System.nanoTime() to presetKey
    }

    fun consumeCameraPreset(requestId: Long) {
        if (pendingCameraPreset.value?.first == requestId) {
            pendingCameraPreset.value = null
        }
    }

    /**
     * Resets avatar pose offsets and dispatches a one-shot skeleton reset request observed by
     * `WorldScreen` to invoke `renderer.resetAvatarSkeleton(session.selfId)`.
     */
    fun requestAvatarSkeletonReset() {
        resetAvatarPose()
        val nextId = maxOf(System.nanoTime(), (pendingSkeletonReset.value ?: 0L) + 1L)
        pendingSkeletonReset.value = nextId
    }

    fun consumeAvatarSkeletonReset(requestId: Long) {
        if (pendingSkeletonReset.value == requestId) {
            pendingSkeletonReset.value = null
        }
    }

    // ---- Local & Internet MCP Server Control & Safety (delegated to ViewerHostMcpController) ----
    suspend fun ensureMcpTokensLoaded() {
        if (mcpBearerToken.value.isNotEmpty() &&
            mcpRelayToken.value.isNotEmpty() &&
            externalRoutineTriggerToken.value.isNotEmpty()
        ) {
            return
        }
        withContext(Dispatchers.IO) {
            mcpTokensMutex.withLock {
                if (mcpBearerToken.value.isEmpty()) {
                    mcpBearerToken.value = prefs.mcpBearerToken
                }
                if (mcpRelayToken.value.isEmpty()) {
                    mcpRelayToken.value = prefs.mcpRelayToken
                }
                if (externalRoutineTriggerToken.value.isEmpty()) {
                    externalRoutineTriggerToken.value = prefs.externalRoutineTriggerToken
                }
            }
        }
    }

    fun ensureMcpTokensLoadedAsync() {
        if (mcpBearerToken.value.isNotEmpty() &&
            mcpRelayToken.value.isNotEmpty() &&
            externalRoutineTriggerToken.value.isNotEmpty()
        ) {
            return
        }
        val _ = scope.launch(Dispatchers.IO) {
            ensureMcpTokensLoaded()
        }
    }

    fun setMcpServerEnabled(enabled: Boolean) = mcpController.setMcpServerEnabled(enabled)

    fun setAppFunctionsEnabled(enabled: Boolean) = mcpController.setAppFunctionsEnabled(enabled)

    fun setExternalRoutineIntentEnabled(enabled: Boolean) = mcpController.setExternalRoutineIntentEnabled(enabled)

    fun rotateExternalRoutineTriggerToken() = mcpController.rotateExternalRoutineTriggerToken()

    fun runRoutineFromTrigger(
        routineId: String,
        triggerSource: String,
        userInitiated: Boolean = false,
    ): Boolean = mcpController.runRoutineFromTrigger(
        routineId = routineId,
        triggerSource = triggerSource,
        userInitiated = userInitiated,
    )

    fun syncAppFunctions(forcePushAll: Boolean = false) = mcpController.syncAppFunctions(forcePushAll)

    fun setMcpAccessScope(scopeMode: McpAccessScope) = mcpController.setMcpAccessScope(scopeMode)

    fun setMcpLanEnabled(lan: Boolean) = mcpController.setMcpLanEnabled(lan)

    fun setMcpPublicEndpointUrl(url: String) = mcpController.setMcpPublicEndpointUrl(url)

    fun setMcpRelayUrl(url: String) = mcpController.setMcpRelayUrl(url)

    fun setMcpPort(port: Int) = mcpController.setMcpPort(port)

    fun rotateMcpBearerToken() = mcpController.rotateMcpBearerToken()

    fun rotateMcpRelayToken() = mcpController.rotateMcpRelayToken()

    fun setMcpToolPermission(toolName: String, perm: McpToolPermission) = mcpController.setMcpToolPermission(toolName, perm)

    fun applyMcpPermissionProfile(profile: McpPermissionProfile) = mcpController.applyMcpPermissionProfile(profile)

    fun resolveMcpApproval(requestId: String, choice: McpApprovalChoice) = mcpController.resolveMcpApproval(requestId, choice)

    fun extendMcpApproval(requestId: String) = mcpController.extendMcpApproval(requestId)

    fun setMcpApprovalTimeoutMs(timeoutMs: Long) = mcpController.setMcpApprovalTimeoutMs(timeoutMs)

    fun triggerMcpKillSwitch(source: String = "HUD") = mcpController.triggerMcpKillSwitch(source)

    /**
     * Execute a single MCP tool entirely in-process through [mcpPolicy] and the live [mcpBridge]
     * without starting [McpBridgeService] or binding network sockets.
     */
    suspend fun executeLocalMcpTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
        clientName: String = QuickRoutineRunner.DEFAULT_CLIENT_NAME,
    ): McpExecutionResult = mcpController.executeLocalMcpTool(toolName, arguments, clientName)

    suspend fun executeCommandPaletteTool(
        toolName: String,
        arguments: JsonObject = buildJsonObject {},
    ): McpExecutionResult = mcpController.executeCommandPaletteTool(toolName, arguments)

    fun recordRecentCommandPaletteId(commandId: String) = mcpController.recordRecentCommandPaletteId(commandId)

    @IgnorableReturnValue
    fun startQuickRoutine(routine: QuickRoutine): QuickRoutineStartResult = mcpController.startQuickRoutine(routine)

    fun stopQuickRoutine() = mcpController.stopQuickRoutine()

    fun dismissQuickRoutineStatus() = mcpController.dismissQuickRoutineStatus()

    fun undoLastQuickRoutine() = mcpController.undoLastQuickRoutine()

    fun saveCustomRoutine(routine: QuickRoutine) = mcpController.saveCustomRoutine(routine)

    fun deleteCustomRoutine(routineId: String) = mcpController.deleteCustomRoutine(routineId)

    fun moveCustomRoutine(routineId: String, delta: Int) = mcpController.moveCustomRoutine(routineId, delta)

    fun saveAutomationRule(rule: app.linkpoint.core.mcp.AutomationRule) = mcpController.saveAutomationRule(rule)

    fun setAutomationRuleEnabled(ruleId: String, enabled: Boolean) = mcpController.setAutomationRuleEnabled(ruleId, enabled)

    fun deleteAutomationRule(ruleId: String) = mcpController.deleteAutomationRule(ruleId)

    fun undoLastAutomationExecution() = mcpController.undoLastAutomationExecution()

    fun dismissAutomationBanner() = mcpController.dismissAutomationBanner()

    fun resetMcpKillSwitch() = mcpController.resetMcpKillSwitch()

    fun clearMcpAuditLog() = mcpController.clearMcpAuditLog()

    @IgnorableReturnValue
    fun requestAppNavigation(
        tab: String? = null,
        moreScreen: String? = null,
        clearMoreScreen: Boolean = false,
        worldTool: String? = null,
        zenMode: Boolean? = null,
        startupOverlay: String? = null,
        preserveReturnDestination: Boolean = false,
        pushMoreScreen: Boolean = false,
    ): Long {
        val stamp = navigationRequestSeq.incrementAndGet()
        if (!tab.isNullOrBlank()) {
            val cleanTab = tab.trim().uppercase()
            pendingTabReturnPreserve.value = if (preserveReturnDestination) stamp else null
            pendingTabNavigation.value = stamp to cleanTab
        }
        if (clearMoreScreen) {
            pendingMorePush.value = null
            pendingMoreNavigation.value = stamp to null
        } else if (!moreScreen.isNullOrBlank()) {
            val cleanMore = moreScreen.trim().uppercase()
            pendingMorePush.value = if (pushMoreScreen) stamp else null
            pendingMoreNavigation.value = stamp to cleanMore
        }
        if (!worldTool.isNullOrBlank()) {
            val cleanTool = worldTool.trim().uppercase()
            pendingWorldToolNavigation.value = stamp to cleanTool
        }
        if (zenMode != null) {
            pendingZenModeRequest.value = stamp to zenMode
        }
        if (!startupOverlay.isNullOrBlank()) {
            val cleanOverlay = startupOverlay.trim().uppercase()
            pendingStartupOverlayNavigation.value = stamp to cleanOverlay
        }
        return stamp
    }

    fun reportAppTab(tabName: String) {
        val pending = pendingTabNavigation.value
        if (pending != null && !pending.second.equals(tabName, ignoreCase = true)) {
            return
        }
        activeAppTab.value = tabName
        bugReporter.noteCurrentScreen(tabName)
    }

    fun consumeTabNavigation(requestId: Long) {
        if (pendingTabNavigation.value?.first == requestId) pendingTabNavigation.value = null
        if (pendingTabReturnPreserve.value == requestId) pendingTabReturnPreserve.value = null
    }

    /**
     * Queues a one-shot request to reveal [itemId] in `InventoryScreen` (resolving links to their
     * original item) and switches the app destination to `INVENTORY`.
     */
    fun requestInventoryReveal(itemId: UUID, fallbackName: String? = null) {
        val stamp = System.nanoTime()
        pendingInventoryReveal.value = PendingInventoryRevealRequest(
            requestId = stamp,
            itemId = itemId,
            fallbackName = fallbackName,
        )
        requestAppNavigation(tab = "INVENTORY", clearMoreScreen = true)
    }

    fun consumeInventoryReveal(requestId: Long) {
        if (pendingInventoryReveal.value?.requestId == requestId) pendingInventoryReveal.value = null
    }

    /**
     * Queues a one-shot request to focus [wearableType] (and optional layer [itemId]) in
     * `AppearanceEditorTab`, selects the `appearance` sub-view on `OUTFITS`, and switches the app
     * destination to `OUTFITS`.
     */
    fun requestWearableEdit(wearableType: WearableType, itemId: UUID? = null) {
        val stamp = System.nanoTime()
        pendingWearableEdit.value = PendingWearableEditRequest(
            requestId = stamp,
            wearableType = wearableType,
            itemId = itemId,
        )
        subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "appearance")
        requestAppNavigation(tab = "OUTFITS", clearMoreScreen = true)
    }

    fun consumeWearableEdit(requestId: Long) {
        if (pendingWearableEdit.value?.requestId == requestId) pendingWearableEdit.value = null
    }

    /**
     * Queues a one-shot request to select the live scene object [localId] in `BuildStudioSheet`
     * on [initialTab] and switches the app destination to `WORLD`.
     */
    fun requestBuildStudioEdit(
        localId: Long,
        initialTab: BuildStudioTab = BuildStudioTab.OBJECT,
    ) {
        val stamp = System.nanoTime()
        pendingBuildStudioEdit.value = PendingBuildStudioEditRequest(
            requestId = stamp,
            localId = localId,
            initialTab = initialTab,
        )
        requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
    }

    fun consumeBuildStudioEdit(requestId: Long) {
        if (pendingBuildStudioEdit.value?.requestId == requestId) pendingBuildStudioEdit.value = null
    }

    /**
     * Queues a one-shot desktop build command for `WorldScreen` / `BuildStudioSheet`.
     *
     * `UNDO` and `REDO` are ignored when Build Studio is closed or has no available history so
     * they never unexpectedly open Build Studio. `TOGGLE_BUILD_TOOLS` only navigates to `WORLD`
     * when opening Build Studio.
     */
    fun requestDesktopBuildCommand(command: DesktopBuildCommand) {
        val isBuildStudioOpen = activeWorldToolName.value.equals("BUILD_STUDIO", ignoreCase = true)
        when (command) {
            DesktopBuildCommand.UNDO -> {
                if (!isBuildStudioOpen || !buildUndoRedoAvailability.value.canUndo) return
            }

            DesktopBuildCommand.REDO -> {
                if (!isBuildStudioOpen || !buildUndoRedoAvailability.value.canRedo) return
            }

            DesktopBuildCommand.TOGGLE_BUILD_TOOLS -> {
                val requestId = navigationRequestSeq.incrementAndGet()
                pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
                    requestId = requestId,
                    command = command,
                )
                if (!isBuildStudioOpen) {
                    val _ = requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
                }
                return
            }

            DesktopBuildCommand.MODE_FOCUS,
            DesktopBuildCommand.MODE_MOVE,
            DesktopBuildCommand.MODE_ROTATE,
            DesktopBuildCommand.MODE_STRETCH,
            -> {
                val requestId = navigationRequestSeq.incrementAndGet()
                pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
                    requestId = requestId,
                    command = command,
                )
                val _ = requestAppNavigation(tab = "WORLD", clearMoreScreen = true)
                return
            }
        }
        val requestId = navigationRequestSeq.incrementAndGet()
        pendingDesktopBuildCommand.value = PendingDesktopBuildCommand(
            requestId = requestId,
            command = command,
        )
    }

    fun consumeDesktopBuildCommand(requestId: Long) {
        if (pendingDesktopBuildCommand.value?.requestId == requestId) {
            pendingDesktopBuildCommand.value = null
        }
    }

    fun reportBuildUndoRedoAvailability(canUndo: Boolean, canRedo: Boolean) {
        val next = BuildUndoRedoAvailability(canUndo = canUndo, canRedo = canRedo)
        if (buildUndoRedoAvailability.value != next) {
            buildUndoRedoAvailability.value = next
        }
    }

    fun reportMoreSubscreen(screenName: String?) {
        val pending = pendingMoreNavigation.value
        if (pending != null && !pending.second.equals(screenName, ignoreCase = true)) {
            return
        }
        activeMoreSubscreen.value = screenName
        if (screenName != null) bugReporter.noteCurrentScreen(screenName)
    }

    fun consumeMoreNavigation(requestId: Long) {
        if (pendingMoreNavigation.value?.first == requestId) pendingMoreNavigation.value = null
        if (pendingMorePush.value == requestId) pendingMorePush.value = null
    }

    fun reportWorldTool(toolName: String) {
        activeWorldToolName.value = toolName
    }

    fun consumeWorldToolNavigation(requestId: Long) {
        if (pendingWorldToolNavigation.value?.first == requestId) pendingWorldToolNavigation.value = null
    }

    fun reportZenMode(enabled: Boolean) {
        zenModeActive.value = enabled
        layoutPackController.setZen(enabled)
    }

    fun consumeZenModeRequest(requestId: Long) {
        if (pendingZenModeRequest.value?.first == requestId) pendingZenModeRequest.value = null
    }

    fun reportStartupOverlay(overlayName: String) {
        activeStartupOverlay.value = overlayName
    }

    fun consumeStartupOverlayNavigation(requestId: Long) {
        if (pendingStartupOverlayNavigation.value?.first == requestId) pendingStartupOverlayNavigation.value = null
    }

    fun updateLatestWorldStats(stats: WorldStats) {
        latestWorldStats.value = stats
    }

    fun startLocalGrid(shareable: Boolean = false) {
        val intent = Intent(app, LocalGridService::class.java)
            .putExtra(LocalGridService.EXTRA_ENABLED, true)
            .putExtra(LocalGridService.EXTRA_SHAREABLE, shareable)
        startLocalGridForegroundService(
            appInForeground = appInForeground.value,
            serviceRunning = LocalGridService.activeInstance != null,
            currentStatus = LocalGridRuntime.status.value,
            currentLocalGridEnabled = prefs.localGridEnabled,
            setLocalGridEnabled = { prefs.localGridEnabled = it },
            setLocalGridShareable = { prefs.localGridShareable = shareable },
            updateStatus = { LocalGridRuntime.update(it) },
            startForegroundService = { app.startForegroundService(intent) },
            backgroundStartMessage =
            localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_BACKGROUND_START)),
            foregroundServiceFailureMessage =
            localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_FOREGROUND_SERVICE_FAILED)),
        )
    }

    fun stopLocalGrid() {
        prefs.localGridEnabled = false
        app.stopService(Intent(app, LocalGridService::class.java))
        LocalGridRuntime.update(LocalGridStatus.Stopped)
    }

    fun setAuroraSkyForcePreview(preview: Boolean) {
        auroraSettings.update { it.copy(skyAuroraForcePreview = preview).normalized() }
    }

    fun setAuroraFogDensityMultiplier(multiplier: Float) {
        val clamped = multiplier.coerceIn(0f, 2f)
        prefs.auroraFogDensityMultiplier = clamped
        auroraSettings.update { it.copy(fogDensityMultiplier = clamped).normalized() }
    }

    fun setAuroraBloomStrength(strength: Float) {
        val clamped = strength.coerceIn(0f, 1.5f)
        prefs.auroraBloomStrength = clamped
        auroraSettings.update { it.copy(bloomStrength = clamped).normalized() }
    }

    fun setAuroraProgressiveAvatarStreaming(enabled: Boolean) {
        prefs.auroraProgressiveAvatarStreaming = enabled
        auroraSettings.update { it.copy(progressiveAvatarStreaming = enabled).normalized() }
    }

    fun setAuroraAvatarLoadingSilhouetteMode(mode: app.linkpoint.core.env.AvatarLoadingSilhouetteMode) {
        prefs.auroraAvatarLoadingSilhouetteMode = mode
        auroraSettings.update { it.copy(avatarLoadingSilhouetteMode = mode).normalized() }
    }

    fun setLocalHoverHeight(zMeters: Float, syncImmediately: Boolean = false) {
        val raw = if (zMeters.isFinite()) zMeters.coerceIn(ViewerSession.MIN_HOVER_HEIGHT, ViewerSession.MAX_HOVER_HEIGHT) else 0f
        val clamped = if (kotlin.math.abs(raw) < 0.004f) 0f else raw
        localHoverHeight.value = clamped
        session.selfId?.let { prefs.setAvatarHoverHeight(it, clamped) }
        session.setLocalHoverHeight(clamped, syncToGrid = syncImmediately)
        hoverSyncDebouncer.schedule(clamped, syncImmediately)
    }

    /**
     * Record that a Filament engine attempt is starting, synchronously, so a
     * native crash during engine creation is detected at next launch and either
     * steps Vulkan down to Filament OpenGL ES with a fallback latch or
     * auto-reverts to Lumiya GLES (see [interruptedRenderAttemptApi]).
     */
    fun beginRenderAttempt(resolvedApi: FilamentBackendApi? = null) {
        if (renderEngineBackend.value == RenderEngineBackend.FILAMENT) {
            prefs.renderAttemptMarker = RenderBackendProbe.encodeRenderAttemptMarker(
                apiPreference = filamentGraphicsApi.value,
                resolvedApi = resolvedApi,
            )
        }
    }

    /** Clear the render-attempt marker once any engine is ready (success or fallback). */
    fun completeRenderAttempt() {
        if (prefs.renderAttemptMarker.isNotEmpty()) {
            prefs.renderAttemptMarker = ""
        }
    }

    fun setRenderEngineBackend(backend: RenderEngineBackend) {
        if (backend != RenderEngineBackend.FILAMENT) {
            completeRenderAttempt()
        }
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        prefs.renderEngineBackendKey = backend.key
        renderEngineBackend.value = backend
        val cur = renderBackendStatus.value
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = backend,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = filamentGraphicsApi.value,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
        )
    }

    fun setFilamentGraphicsApi(api: FilamentGraphicsApi) {
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        prefs.filamentGraphicsApiKey = api.key
        filamentGraphicsApi.value = api
        val cur = renderBackendStatus.value
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = renderEngineBackend.value,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = api,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
        )
    }

    fun updateRenderBackendStatus(status: RenderBackendStatus) {
        renderBackendStatus.update { current ->
            RenderBackendProbe.mergeRenderBackendStatus(
                current = current,
                incoming = status,
            )
        }
    }

    fun refreshRenderBackendCapabilityAsync(): kotlinx.coroutines.Job = scope.launch(
        renderBackendProbeDispatcher,
    ) {
        try {
            refreshRenderBackendCapability()
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            renderBackendProbeFailure = t
            throw t
        }
    }

    private fun refreshRenderBackendCapability() {
        val (major, minor) = RenderBackendProbe.detectDeviceGlEsVersion(app)
        val vulkanCapability = RenderBackendProbe.detectDeviceVulkanCapability(
            context = app,
            allowEglProbe = true,
            prefs = prefs,
        )
        renderBackendStatus.update { current ->
            RenderBackendProbe.mergeAsyncCapabilityRefresh(
                current = current,
                requestedBackend = renderEngineBackend.value,
                filamentApiPreference = filamentGraphicsApi.value,
                glesMajor = major,
                glesMinor = minor,
                vulkanCapability = vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            )
        }
        val probedRenderer = vulkanCapability.gpuRenderer.trim()
        val updatedProfile = _deviceHardwareProfile.updateAndGet { current ->
            current.copy(
                glesMajor = if (major > 0) major else current.glesMajor,
                glesMinor = if (major > 0) minor else current.glesMinor,
                vulkanSupported = vulkanCapability.supported || current.vulkanSupported,
                vulkanMajor = if (vulkanCapability.major > 0) vulkanCapability.major else current.vulkanMajor,
                vulkanMinor = if (vulkanCapability.minor > 0) vulkanCapability.minor else current.vulkanMinor,
                gpuRenderer = probedRenderer.ifBlank { current.gpuRenderer },
            )
        }
        if (probedRenderer.isNotBlank()) {
            val resolvedTier = classifyDeviceTier(updatedProfile)
            if (resolvedTier != deviceTier) {
                applyRuntimeDeviceTierReclassification(resolvedTier, updatedProfile)
            }
        }
    }

    fun applyRuntimeDeviceTierReclassification(
        newTier: DeviceTier,
        profile: DeviceHardwareProfile = _deviceHardwareProfile.value,
    ) {
        val nextDefaults = DeviceTierDefaults.forTier(newTier)
        prefs.updateDeviceTierDefaults(nextDefaults)
        ViewerHostBridge.updateRuntimeDeviceTier(app, profile, newTier)
        _deviceHardwareProfile.value = profile
        _deviceTier.value = newTier
        webViewStorage.updateMaxProfiles(nextDefaults.maxWebViewProfiles)
        chatLogStore.updateMaxLogBytes(
            newMaxLogBytes = nextDefaults.chatLogMaxBytes,
            newMaxGlobalLogBytes = nextDefaults.chatLogGlobalMaxBytes,
        )
        outfitLookbookStore.updateLimits(
            maxTotalBytes = nextDefaults.outfitLookbookMaxBytes,
            maxFilesPerAccount = nextDefaults.outfitLookbookMaxFilesPerAccount,
        )
        snapshotJournalStore.updateLimits(
            maxTotalBytes = nextDefaults.snapshotJournalMaxBytes,
            maxEntriesPerAccount = nextDefaults.snapshotJournalMaxEntriesPerAccount,
        )
        lindenLedgerStore.updateLimits(
            maxRecords = nextDefaults.lindenLedgerMaxRecordsPerAccount,
            maxTotalBytes = nextDefaults.lindenLedgerMaxBytes,
        )
        notecardDraftStore.updateLimits(
            maxDraftsPerAccount = nextDefaults.notecardDraftMaxDraftsPerAccount,
            maxTotalBytes = nextDefaults.notecardDraftMaxBytes,
        )
        offlineOutboxStore.updateLimits(
            maxCachedPeersPerAccount = nextDefaults.offlineOutboxMaxCachedPeersPerAccount,
            maxTotalBytes = nextDefaults.offlineOutboxMaxBytes,
            maxStagedBuildBytes = nextDefaults.offlineOutboxStagedBuildsMaxBytes,
        )
        studioBuildSyncManifestStore.updateLimits(
            maxTotalBytes = nextDefaults.studioBuildSyncManifestMaxBytes,
        )
        offlineInventorySnapshotStore.updateLimits(
            maxBytesPerAccount = nextDefaults.inventorySnapshotMaxBytesPerAccount,
            maxTotalBytes = nextDefaults.inventorySnapshotMaxTotalBytes,
            maxItemsPerAccount = nextDefaults.inventorySnapshotMaxItemsPerAccount,
        )
        bugReporter.updateMaxReportsDirBytes(nextDefaults.bugReportsMaxBytes)
        MobileMaterialCompiler.updateMaxCacheBytes(nextDefaults.filamatCacheMaxBytes, app)
        appSearchIndexManager.updateLimits(
            maxLandmarks = nextDefaults.appSearchMaxLandmarks,
            maxFriends = nextDefaults.appSearchMaxFriends,
        )
        chatIntelligenceController.updateMaxTrackedThreads(nextDefaults.chatAiMaxTrackedThreads)
        if (!nextDefaults.chatAiNativeMlKitEnabled) {
            chatIntelligenceController.onNativeMlKitDisabled()
        }
        appSearchSyncController.resetCachedSnapshots()
        session.applyDeviceTier(newTier)
        localTextureController.syncStudioLocalAssetStoreBudget(newTier)
        (assetHttp as? OkHttpViewerHttp)?.updateConcurrencyLimits(
            maxRequestsPerHost = if (newTier == DeviceTier.CONSTRAINED) {
                ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
            } else {
                ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
            },
            maxRequests = if (newTier == DeviceTier.CONSTRAINED) {
                ASSET_HTTP_MAX_REQUESTS_CONSTRAINED
            } else {
                ASSET_HTTP_MAX_REQUESTS_STANDARD
            },
        )
        (capabilityHttp as? OkHttpViewerHttp)?.updateConcurrencyLimits(
            maxRequestsPerHost = if (newTier == DeviceTier.CONSTRAINED) {
                CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
            } else {
                CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
            },
            maxRequests = if (newTier == DeviceTier.CONSTRAINED) {
                CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED
            } else {
                CAPABILITY_HTTP_MAX_REQUESTS_STANDARD
            },
        )
        WorldPicker.configureForTier(newTier)
        DynamicCubemap.trimForMaxCubemapSize(RenderTierPolicy.forTier(newTier).skyCubemapSize)
        val _ = activeRenderEngineRegistry.dispatchDeviceTier(newTier)

        if (!prefs.hasPersistedKey("shadow_detail")) {
            shadowDetail.value = prefs.shadowDetail
        }
        if (!prefs.hasPersistedKey("ssao_quality")) {
            ssaoQuality.value = prefs.ssaoQuality
        }
        if (!prefs.hasPersistedKey("glow_on")) {
            glowOn.value = prefs.glowOn
        }
        if (!prefs.hasPersistedKey("dynamic_sky_ibl")) {
            dynamicSkyIbl.value = prefs.dynamicSkyIbl
        }
        if (!prefs.hasPersistedKey("draw_distance_meters")) {
            drawDistanceMeters.value = prefs.drawDistanceMeters
        }
        if (!prefs.hasPersistedKey("max_drawn_objects")) {
            maxDrawnObjects.value = prefs.maxDrawnObjects
        }
        val resolvedVramMb = prefs.vramBudgetMb
        if (!prefs.hasPersistedKey("vram_budget_mb")) {
            vramBudgetMb.value = resolvedVramMb
        }
        applyRenderMemoryBudget(resolvedVramMb)
        mapTileLoader.updateCacheLimits(
            maxMemoryEntries = nextDefaults.worldMapTileBitmapCacheEntries,
            maxMemoryBytes = memoryBudgetProfile.mapTileCacheBytes,
            maxTileDimensionPx = mapTileMaxDimensionPx(newTier),
            preferRgb565 = newTier == DeviceTier.CONSTRAINED,
        )
        val streamingTier = AssetStreamingTier.fromDeviceTier(newTier)
        sculpts.updateTierLimits(streamingTier)
        meshes.updateTierLimits(streamingTier)
        materials.updateTierLimits(streamingTier)
        legacyMaterials.updateTierLimits(streamingTier)
        animations.updateTierLimits(streamingTier)
        sounds.updateTierLimits(streamingTier)
        soundController.updateMaxBinauralSources(nextDefaults.maxBinauralAudioSources)
        voiceLiveCaptions.updateMaxStoredSegments(nextDefaults.voiceCaptionMaxStoredSegments)
        val prevTextureMaxDim = textures.maxDimension
        textures.updateTierLimits(TextureMemoryTier.fromDeviceTier(newTier))
        if (!prefs.hasPersistedKey("max_texture_dimension")) {
            textures.updateMaxDimension(prefs.maxTextureDimension)
        }
        val currentTextureMaxDim = textures.maxDimension
        maxTextureDimension.value = currentTextureMaxDim
        val _ = sharedRenderPool.onMaxTextureDimensionChanged(prevTextureMaxDim, currentTextureMaxDim)
        if (currentTextureMaxDim < prevTextureMaxDim) {
            val _ = activeRenderEngineRegistry.dispatchInvalidateGpuCaches(
                flushTextures = true,
                flushGeometry = false,
            )
        }
        if (!prefs.hasPersistedKey("mesh_lod_factor")) {
            lodFactor.value = prefs.lodFactor
        }
        if (!prefs.hasPersistedKey("max_avatar_complexity")) {
            maxAvatarComplexity.value = prefs.maxAvatarComplexity
        }
        if (!prefs.hasPersistedKey("avatar_physics_detail")) {
            avatarPhysicsDetail.value = prefs.avatarPhysicsDetail
        }
        if (!prefs.hasPersistedKey("shadow_resolution_scale")) {
            shadowResolutionScale.value = prefs.shadowResolutionScale
        }
        if (!prefs.hasPersistedKey("anti_aliasing_mode")) {
            antiAliasingMode.value = prefs.antiAliasingMode
        }
        if (!prefs.hasPersistedKey("frame_rate_cap")) {
            _frameRateCap.value = FrameRateCap.byKey(prefs.frameRateCapKey)
        }
        // Aurora propagation stays with the other unset-key StateFlow updates, ahead of the
        // cellular/cache side effects below, so a failure there cannot leave it stale.
        val updateGodRays = !prefs.hasPersistedKey("aurora_god_rays_enabled")
        val updateSkyAurora = !prefs.hasPersistedKey("aurora_sky_enabled")
        if (updateGodRays || updateSkyAurora) {
            auroraSettings.update { current ->
                current.copy(
                    godRaysEnabled = if (updateGodRays) prefs.auroraGodRaysEnabled else current.godRaysEnabled,
                    skyAuroraEnabled = if (updateSkyAurora) prefs.auroraSkyEnabled else current.skyAuroraEnabled,
                ).normalized()
            }
        }
        // Every unset-key StateFlow update lands before the cellular/cache side
        // effects below, so a failure there cannot leave trailing flows stale.
        val updatePredictivePreloading = !prefs.hasPersistedKey("predictive_texture_preloading")
        if (updatePredictivePreloading) {
            predictiveTexturePreloading.value = prefs.predictiveTexturePreloading
        }
        if (!prefs.hasPersistedKey("keep_world_scene_in_background")) {
            keepWorldSceneInBackground.value = prefs.keepWorldSceneInBackground
        }
        if (!prefs.hasPersistedKey("pbr_materials_enabled")) {
            pbrMaterialsEnabled.value = prefs.pbrMaterialsEnabled
        }
        if (!prefs.hasPersistedKey("crt_effects_enabled")) {
            crtEffectsEnabled.value = prefs.crtEffectsEnabled
        }
        if (!prefs.hasPersistedKey("glass_effects_enabled")) {
            glassEffectsEnabled.value = prefs.glassEffectsEnabled
        }
        if (!prefs.hasPersistedKey("environment_acoustics_enabled")) {
            val nextEnvAcoustics = prefs.environmentAcousticsEnabled
            audioSettings.update { current ->
                if (current.environmentAcousticsEnabled == nextEnvAcoustics) {
                    current
                } else {
                    current.copy(environmentAcousticsEnabled = nextEnvAcoustics)
                }
            }
        }
        val previousSystemSearchEnabled = systemSearchIndexingEnabled.value
        if (!prefs.hasPersistedKey(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED)) {
            systemSearchIndexingEnabled.value = prefs.systemSearchIndexingEnabled
        }
        if (previousSystemSearchEnabled && !systemSearchIndexingEnabled.value) {
            cancelAppSearchFriendsSync(resetCache = true)
            scope.launch(Dispatchers.IO) {
                val _ = appSearchIndexManager.clearAll()
                appSearchIndexManager.close()
            }
        }
        val resolvedCacheLimitMb = if (!prefs.hasPersistedKey("cache_total_limit_mb")) {
            prefs.cacheTotalLimitMb.also { cacheTotalLimitMb.value = it }
        } else {
            null
        }
        if (updatePredictivePreloading) {
            runCatching { syncCellularDataSaverRuntime() }
                .onFailure { t ->
                    val _ = bugReporter.captureException(
                        throwable = t,
                        title = "Cellular data saver sync failed during tier reclassification",
                    )
                }
        }
        if (resolvedCacheLimitMb != null) {
            runCatching { applyCacheTotalLimitMbAsync(resolvedCacheLimitMb) }
                .onFailure { t ->
                    val _ = bugReporter.captureException(
                        throwable = t,
                        title = "Cache limit reconfigure failed during tier reclassification",
                    )
                }
        }
    }

    fun dismissRenderFallbackNotice() {
        val cur = renderBackendStatus.value
        if (!cur.noticeDismissed) {
            renderBackendStatus.value = cur.copy(noticeDismissed = true)
        }
    }

    /**
     * Dismiss the fallback or crash-recovery notice from Graphics Settings, clearing any
     * persisted crash-recovery revert notice so it does not reappear after restart/reboot.
     */
    fun dismissPersistedRenderFallbackNotice() {
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        val cur = renderBackendStatus.value
        if (cur.crashRecoveryReverted) {
            renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
                requested = renderEngineBackend.value,
                glesMajor = cur.detectedGlesMajor,
                glesMinor = cur.detectedGlesMinor,
                filamentApiPreference = filamentGraphicsApi.value,
                vulkanCapability = cur.vulkanCapability,
                vulkanRuntimeFallbackLatch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, app),
            ).copy(noticeDismissed = true)
        } else if (!cur.noticeDismissed) {
            renderBackendStatus.value = cur.copy(noticeDismissed = true)
        }
    }

    /**
     * Explicitly retry Filament / Vulkan from Graphics Settings: clears any persisted
     * crash-recovery revert notice and any per-fingerprint Vulkan Auto-mode crash latch,
     * restores Filament (and the interrupted API preference when recovering from crash-revert),
     * re-evaluates pre-flight status, and increments [renderEngineRetryNonce].
     */
    fun retryFilamentOrVulkanRenderer() {
        val cur = renderBackendStatus.value
        if (prefs.renderCrashRecoveryNotice.isNotEmpty()) {
            prefs.renderCrashRecoveryNotice = ""
        }
        RenderBackendProbe.clearVulkanAutoFallback(prefs)
        val targetApi = if (cur.crashRecoveryReverted) {
            cur.requestedFilamentApi
        } else {
            filamentGraphicsApi.value
        }
        prefs.renderEngineBackendKey = RenderEngineBackend.FILAMENT.key
        renderEngineBackend.value = RenderEngineBackend.FILAMENT
        prefs.filamentGraphicsApiKey = targetApi.key
        filamentGraphicsApi.value = targetApi
        renderBackendStatus.value = RenderBackendProbe.evaluatePreFlight(
            requested = RenderEngineBackend.FILAMENT,
            glesMajor = cur.detectedGlesMajor,
            glesMinor = cur.detectedGlesMinor,
            filamentApiPreference = targetApi,
            vulkanCapability = cur.vulkanCapability,
            vulkanRuntimeFallbackActive = false,
        )
        renderEngineRetryNonce.update { it + 1 }
    }

    fun currentGraphicsSnapshot(): GraphicsQualitySnapshot = GraphicsQualitySnapshot(
        drawDistanceMeters = drawDistanceMeters.value,
        maxDrawnObjects = maxDrawnObjects.value,
        lodFactor = lodFactor.value,
        dynamicResolutionEnabled = dynamicResolutionEnabled.value,
        shadowDetail = shadowDetail.value,
        shadowResolutionScale = shadowResolutionScale.value,
        glowOn = glowOn.value,
        bounceLightLevel = bounceLightLevel.value,
        adaptiveExposure = adaptiveExposure.value,
        dynamicSkyIbl = dynamicSkyIbl.value,
        gpuSkinningEnabled = gpuSkinningEnabled.value,
        vramBudgetMb = vramBudgetMb.value,
        maxTextureDimension = maxTextureDimension.value,
        maxAvatarComplexity = maxAvatarComplexity.value,
        avatarPhysicsDetail = avatarPhysicsDetail.value,
        antiAliasingMode = antiAliasingMode.value,
        ssaoQuality = ssaoQuality.value,
        ssrEnabled = ssrEnabled.value,
        keepWorldSceneInBackground = keepWorldSceneInBackground.value,
        predictiveTexturePreloading = predictiveTexturePreloading.value,
        auroraGodRaysEnabled = auroraSettings.value.godRaysEnabled,
        auroraSkyEnabled = auroraSettings.value.skyAuroraEnabled,
        pbrMaterialsEnabled = pbrMaterialsEnabled.value,
    )

    fun applyGraphicsSnapshot(snapshot: GraphicsQualitySnapshot) {
        val s = snapshot.clamped()
        setDrawDistanceMeters(s.drawDistanceMeters)
        setMaxDrawnObjects(s.maxDrawnObjects)
        setLodFactor(s.lodFactor)
        setDynamicResolutionEnabled(s.dynamicResolutionEnabled)
        setShadowDetail(s.shadowDetail)
        setShadowResolutionScale(s.shadowResolutionScale)
        setGlowOn(s.glowOn)
        setBounceLightLevel(s.bounceLightLevel)
        setAdaptiveExposure(s.adaptiveExposure)
        setDynamicSkyIbl(s.dynamicSkyIbl)
        setGpuSkinningEnabled(s.gpuSkinningEnabled)
        setVramBudgetMb(s.vramBudgetMb)
        setMaxTextureDimension(s.maxTextureDimension)
        setMaxAvatarComplexity(s.maxAvatarComplexity)
        setAvatarPhysicsDetail(s.avatarPhysicsDetail)
        setAntiAliasingMode(s.antiAliasingMode)
        setSsaoQuality(s.ssaoQuality)
        setSsrEnabled(s.ssrEnabled)
        setKeepWorldSceneInBackground(s.keepWorldSceneInBackground)
        setPredictiveTexturePreloading(s.predictiveTexturePreloading)
        setAuroraGodRaysEnabled(s.auroraGodRaysEnabled)
        setAuroraSkyEnabled(s.auroraSkyEnabled)
        setPbrMaterialsEnabled(s.pbrMaterialsEnabled)
    }

    fun applyGraphicsPreset(preset: GraphicsPreset) {
        applyGraphicsSnapshot(preset.toSnapshot())
    }

    fun resetGraphicsToRecommended() {
        applyGraphicsPreset(recommendedGraphicsPreset)
    }

    fun saveGraphicsPreset(rawName: String): Boolean {
        val name = SavedGraphicsPresetCodec.sanitizeName(rawName)
        if (name.isEmpty()) return false
        val entry = SavedGraphicsPreset(name = name, snapshot = currentGraphicsSnapshot())
        val updated = (savedGraphicsPresets.value.filterNot { it.name.equals(name, ignoreCase = true) } + entry)
            .takeLast(SavedGraphicsPresetCodec.MAX_SAVED_PRESETS)
        prefs.saveSavedGraphicsPresets(updated)
        savedGraphicsPresets.value = updated
        return true
    }

    fun deleteSavedGraphicsPreset(name: String) {
        val updated = savedGraphicsPresets.value.filterNot { it.name.equals(name, ignoreCase = true) }
        prefs.saveSavedGraphicsPresets(updated)
        savedGraphicsPresets.value = updated
    }

    fun setXrIpdMm(mm: Float) {
        prefs.xrIpdMm = mm
        xrIpdMm.value = prefs.xrIpdMm
    }

    fun setXrHeadTrackingEnabled(on: Boolean) {
        prefs.xrHeadTrackingEnabled = on
        xrHeadTrackingEnabled.value = on
    }

    fun setHandheldGyroEnabled(on: Boolean) {
        prefs.handheldGyroEnabled = on
        _handheldGyroEnabled.value = on
    }

    fun setDisableCameraConstraints(on: Boolean) {
        prefs.disableCameraConstraints = on
        _disableCameraConstraints.value = on
    }

    @androidx.annotation.VisibleForTesting
    var gridLiveInfoFetcherOverride: (suspend (Grid) -> GridLiveInfo)? = null

    suspend fun fetchGridLiveInfo(grid: Grid): GridLiveInfo {
        gridLiveInfoFetcherOverride?.let { return it(grid) }
        return withContext(Dispatchers.IO) {
            val gridHttp: Http = OkHttpViewerHttp(endpointPolicy = endpointPolicyForGrid(grid))
            GridInfoClient.fetchLiveInfo(gridHttp, grid)
        }
    }

    suspend fun addCustomGrid(
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
        tlsFingerprintSha256: String? = null,
    ): Grid = withContext(Dispatchers.IO) {
        val normalized = LoginClient.normalizeLoginUri(rawUri)
        val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = allowCleartextCaps)
        val normalizedTlsFp = EndpointPolicy.normalizeTlsFingerprint(tlsFingerprintSha256)
        require(tlsFingerprintSha256 == null || normalizedTlsFp != null) { "Invalid TLS fingerprint." }
        require(
            normalizedTlsFp == null || (
                EndpointPolicy.isExplicitLocalUrl(normalized) && normalized.startsWith("https://", ignoreCase = true) &&
                    !allowCleartextCaps && !allowInsecureTls
                ),
        ) { "Pinned grids require a local HTTPS endpoint and verified transport." }
        val savedPin = prefs.loadCustomGrids().firstOrNull {
            it.loginUrl.equals(normalized, ignoreCase = true)
        }?.tlsFingerprintSha256
        require(savedPin == null || savedPin == normalizedTlsFp) {
            "Saved grid TLS fingerprint differs. Remove the grid and pair again using a trusted QR code."
        }
        val probePolicy = EndpointPolicy.forGrid(
            allowsLocal = EndpointPolicy.isExplicitLocalUrl(normalized) || allowCleartextCaps,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            tlsFingerprintSha256 = normalizedTlsFp,
        )
        val probeHttp = OkHttpViewerHttp(endpointPolicy = probePolicy)
        val grid = LoginClient.resolveCustomGrid(
            probeHttp,
            rawUri,
            customLabel,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            endpointPolicy = probePolicy,
            tlsFingerprintSha256 = normalizedTlsFp,
        )
        val updated = prefs.addCustomGrid(grid)
        customGrids.value = updated
        if (!isLindenSessionActiveOrReconnecting()) {
            retainedGrid = null
        }
        selectActiveGrid(grid.key)
        grid
    }

    suspend fun updateCustomGrid(
        existingKey: String,
        rawUri: String,
        customLabel: String = "",
        allowCleartextCaps: Boolean = false,
        allowInsecureTls: Boolean = false,
    ): Grid = withContext(Dispatchers.IO) {
        val cleanKey = existingKey.trim().lowercase(Locale.US)
        require(cleanKey.isNotEmpty()) { "Custom grid key cannot be blank." }
        require(cleanKey !in Grid.PRESET_KEYS) { "Preset grids cannot be edited." }
        val existingGrid = prefs.loadCustomGrids().firstOrNull {
            it.key.trim().lowercase(Locale.US) == cleanKey
        } ?: throw IllegalArgumentException("Custom grid not found: $existingKey")

        val normalized = LoginClient.normalizeLoginUri(rawUri)
        val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = allowCleartextCaps)
        val preservedTlsFp = existingGrid.tlsFingerprintSha256.takeIf {
            normalized.equals(existingGrid.loginUrl, ignoreCase = true)
        }
        require(
            existingGrid.tlsFingerprintSha256 == null || (
                preservedTlsFp != null && !allowCleartextCaps && !allowInsecureTls
                ),
        ) { "Remove the pinned grid and pair again to change its endpoint or transport." }
        val probePolicy = EndpointPolicy.forGrid(
            allowsLocal = EndpointPolicy.isExplicitLocalUrl(normalized) || allowCleartextCaps,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            tlsFingerprintSha256 = preservedTlsFp,
        )
        val probeHttp = OkHttpViewerHttp(endpointPolicy = probePolicy)
        val resolved = LoginClient.resolveCustomGrid(
            probeHttp,
            rawUri,
            customLabel,
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            endpointPolicy = probePolicy,
            tlsFingerprintSha256 = preservedTlsFp,
        )
        val sameLoginUrl = resolved.loginUrl.equals(existingGrid.loginUrl, ignoreCase = true)
        val probedMetadataAvailable = resolved.gridInfoUrl.isNotEmpty()
        val updatedGrid = existingGrid.copy(
            label = resolved.label,
            loginUrl = resolved.loginUrl,
            splashUrl = if (probedMetadataAvailable) {
                resolved.splashUrl
            } else if (sameLoginUrl) {
                existingGrid.splashUrl
            } else {
                ""
            },
            destinationsUrl = if (probedMetadataAvailable) {
                resolved.destinationsUrl
            } else if (sameLoginUrl) {
                existingGrid.destinationsUrl
            } else {
                ""
            },
            gridInfoUrl = if (probedMetadataAvailable) {
                resolved.gridInfoUrl
            } else if (sameLoginUrl) {
                existingGrid.gridInfoUrl
            } else {
                ""
            },
            registerUrl = if (probedMetadataAvailable) {
                resolved.registerUrl
            } else if (sameLoginUrl) {
                existingGrid.registerUrl
            } else {
                ""
            },
            passwordUrl = if (probedMetadataAvailable) {
                resolved.passwordUrl
            } else if (sameLoginUrl) {
                existingGrid.passwordUrl
            } else {
                ""
            },
            helpUrl = if (probedMetadataAvailable) {
                resolved.helpUrl
            } else if (sameLoginUrl) {
                existingGrid.helpUrl
            } else {
                ""
            },
            allowCleartextCaps = allowCleartextCaps,
            allowInsecureTls = allowInsecureTls,
            tlsFingerprintSha256 = if (sameLoginUrl) existingGrid.tlsFingerprintSha256 else null,
        )
        val updatedList = prefs.updateCustomGrid(existingGrid.key, updatedGrid)
        finishCustomGridUpdate(
            existingGrid = existingGrid,
            updatedGrid = updatedGrid,
            updatedList = updatedList,
        )
    }

    suspend fun refreshCustomGrid(
        existingKey: String,
        rawUri: String? = null,
        customLabel: String? = null,
        allowCleartextCaps: Boolean? = null,
        allowInsecureTls: Boolean? = null,
    ): Grid = withContext(Dispatchers.IO) {
        val cleanKey = existingKey.trim().lowercase(Locale.US)
        require(cleanKey.isNotEmpty()) { "Custom grid key cannot be blank." }
        require(cleanKey !in Grid.PRESET_KEYS) { "Preset grids cannot be edited." }
        val existingGrid = prefs.loadCustomGrids().firstOrNull {
            it.key.trim().lowercase(Locale.US) == cleanKey
        } ?: throw IllegalArgumentException("Custom grid not found: $existingKey")

        val effectiveUri = rawUri?.trim()?.takeIf { it.isNotEmpty() } ?: existingGrid.loginUrl
        val effectiveLabel = customLabel ?: existingGrid.label
        val effectiveCleartext = allowCleartextCaps ?: existingGrid.allowCleartextCaps
        val effectiveInsecureTls = allowInsecureTls ?: existingGrid.allowInsecureTls

        val normalized = LoginClient.normalizeLoginUri(effectiveUri)
        val _ = EndpointPolicy.requireHttpsOrLoopback(normalized, allowCleartext = effectiveCleartext)
        val preservedTlsFp = existingGrid.tlsFingerprintSha256.takeIf {
            normalized.equals(existingGrid.loginUrl, ignoreCase = true)
        }
        require(
            existingGrid.tlsFingerprintSha256 == null || (
                preservedTlsFp != null && !effectiveCleartext && !effectiveInsecureTls
                ),
        ) { "Remove the pinned grid and pair again to change its endpoint or transport." }
        val probePolicy = EndpointPolicy.forGrid(
            allowsLocal = EndpointPolicy.isExplicitLocalUrl(normalized) || effectiveCleartext,
            allowCleartextCaps = effectiveCleartext,
            allowInsecureTls = effectiveInsecureTls,
            tlsFingerprintSha256 = preservedTlsFp,
        )
        val probeHttp = OkHttpViewerHttp(endpointPolicy = probePolicy)
        val resolved = LoginClient.resolveCustomGrid(
            probeHttp,
            effectiveUri,
            effectiveLabel,
            allowCleartextCaps = effectiveCleartext,
            allowInsecureTls = effectiveInsecureTls,
            endpointPolicy = probePolicy,
            tlsFingerprintSha256 = preservedTlsFp,
        )
        if (resolved.gridInfoUrl.isEmpty()) {
            throw IllegalStateException("Could not fetch /get_grid_info from $normalized")
        }
        val refreshedGrid = existingGrid.copy(
            label = resolved.label,
            loginUrl = resolved.loginUrl,
            splashUrl = resolved.splashUrl,
            destinationsUrl = resolved.destinationsUrl,
            gridInfoUrl = resolved.gridInfoUrl,
            registerUrl = resolved.registerUrl,
            passwordUrl = resolved.passwordUrl,
            helpUrl = resolved.helpUrl,
            allowCleartextCaps = effectiveCleartext,
            allowInsecureTls = effectiveInsecureTls,
            tlsFingerprintSha256 = if (resolved.loginUrl.equals(existingGrid.loginUrl, ignoreCase = true)) {
                existingGrid.tlsFingerprintSha256
            } else {
                null
            },
        )
        val updatedList = prefs.updateCustomGrid(existingGrid.key, refreshedGrid)
        finishCustomGridUpdate(
            existingGrid = existingGrid,
            updatedGrid = refreshedGrid,
            updatedList = updatedList,
        )
    }

    @androidx.annotation.VisibleForTesting
    fun finishCustomGridUpdate(
        existingGrid: Grid,
        updatedGrid: Grid,
        updatedList: List<Grid>,
    ): Grid {
        val cleanKey = existingGrid.key.trim().lowercase(Locale.US)
        val persistedGrid = updatedList.firstOrNull {
            it.key.trim().lowercase(Locale.US) == cleanKey
        } ?: updatedGrid
        val oldCacheKey = GridCacheKey.fromGrid(existingGrid)
        val newCacheKey = GridCacheKey.fromGrid(persistedGrid)
        val oldCacheKeyInUse = updatedList.any { GridCacheKey.fromGrid(it) == oldCacheKey } ||
            Grid.ALL.any { GridCacheKey.fromGrid(it) == oldCacheKey }
        val shouldPurgeOldCacheKey = oldCacheKey != newCacheKey && !oldCacheKeyInUse

        customGrids.value = updatedList
        val isSelectedOrActive = prefs.gridKey.trim().lowercase(Locale.US) == cleanKey ||
            _activeGrid.value.key.trim().lowercase(Locale.US) == cleanKey

        if (shouldPurgeOldCacheKey) {
            val _ = EventReminderScheduler.cancelRemindersForGrid(
                context = app,
                gridScope = oldCacheKey,
            )
            eventReadyKitCoordinator.cancelQueuedForGridScopes(setOf(oldCacheKey))
            if (isSelectedOrActive) {
                if (!isLindenSessionActiveOrReconnecting()) {
                    retainedGrid = null
                }
                val _ = syncActiveGridStateInMemory()
            } else {
                refreshActiveGrid()
            }
            trackGridCacheJob(
                scope.launch(Dispatchers.IO) {
                    gridCacheMutex.withLock {
                        if ((isSelectedOrActive || oldCacheKey == caches.activeGridKey()) &&
                            !isPrimarySessionActiveOrReconnecting()
                        ) {
                            val _ = switchActiveGridCacheForResolvedGridLocked()
                        }
                        if (oldCacheKey != caches.activeGridKey()) {
                            purgeUnusedGridStorageLocked(
                                gridCacheKey = oldCacheKey,
                                legacyGridKey = null,
                            )
                            publishCacheOverview(caches.overview())
                        }
                    }
                },
            )
        } else if (isSelectedOrActive) {
            if (!isLindenSessionActiveOrReconnecting()) {
                retainedGrid = null
            }
            syncActiveGridSelection()
        } else {
            refreshActiveGrid()
        }
        return persistedGrid
    }

    private suspend fun purgeUnusedGridStorageLocked(
        gridCacheKey: String,
        exclusiveScopesToPurge: Set<String> = emptySet(),
        legacyGridKey: String? = null,
        clearDiskCache: () -> Unit = { caches.clearGrid(gridCacheKey) },
    ) {
        cancelPendingAppSearchSyncsForGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!AppSearchNamespaces.matchesGridCacheKey(accountScope, gridCacheKey)) {
                cancelPendingAppSearchSyncsForAccount(accountScope)
            }
        }
        withContext(Dispatchers.Main) {
            webViewStorage.deleteGridStorage(gridCacheKey)
        }
        val _ = runCatching { clearDiskCache() }
        val _ = appSearchIndexManager.clearGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!AppSearchNamespaces.matchesGridCacheKey(accountScope, gridCacheKey)) {
                val _ = appSearchIndexManager.clearAccount(accountScope)
            }
        }
        cancelPendingLookbookWritesForGrid(gridCacheKey)
        val _ = outfitLookbookStore.clearGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!OutfitLookbookStore.matchesGrid(accountScope, gridCacheKey)) {
                cancelPendingLookbookWritesForAccount(accountScope)
                val _ = outfitLookbookStore.clearAccount(accountScope)
            }
        }
        val _ = snapshotJournalStore.clearGrid(gridCacheKey)
        val _ = spatialPinStore.clearGrid(gridCacheKey)
        val _ = scriptDialogShortcutsStore.clearGrid(gridCacheKey)
        val _ = gestureSoundboardStore.clearGrid(gridCacheKey)
        val _ = trackJournalStore.clearGrid(gridCacheKey)
        parcelAudio.clearInMemoryTrackJournalIfGridMatches(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!TrackJournalStore.matchesGrid(accountScope, gridCacheKey)) {
                val _ = trackJournalStore.clearAccount(accountScope)
                parcelAudio.clearInMemoryTrackJournalIfAccountMatches(accountScope)
            }
        }
        val _ = offlineOutboxStore.clearGrid(gridCacheKey)
        refreshOutfitLookbookState()
        chatLogStore.clearGrid(gridCacheKey, legacyGridKey = legacyGridKey)
        lindenLedger.clearGrid(gridCacheKey)
        performanceDeckController.clearGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!PerformanceDeckStore.matchesGrid(accountScope, gridCacheKey)) {
                performanceDeckController.clearAccount(accountScope)
            }
        }
        landWatchdog.clearGrid(gridCacheKey)
        notecardDraftStore.clearGrid(gridCacheKey)
        studioBuildSyncManifestStore.clearGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            studioBuildSyncManifestStore.clearAccount(accountScope)
        }
        hopItineraryController.clearGrid(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!HopItineraryStore.matchesGrid(accountScope, gridCacheKey)) {
                hopItineraryController.clearAccount(accountScope)
            }
        }
        cancelPendingInventorySnapshotWritesForGrid(gridCacheKey)
        offlineInventorySnapshotStore.clearGrid(gridCacheKey)
        cancelPendingGroupNoticeDigestWritesForGrid(gridCacheKey)
        val _ = groupNoticeDigestCacheStore.clearGrid(gridCacheKey)
        clearInMemoryGroupNoticeDigestIfGridMatches(gridCacheKey)
        for (accountScope in exclusiveScopesToPurge) {
            if (!OfflineInventorySnapshotStore.matchesGrid(accountScope, gridCacheKey)) {
                cancelPendingInventorySnapshotWritesForAccount(accountScope)
                offlineInventorySnapshotStore.clearAccount(accountScope)
            }
            if (!GroupNoticeDigestCacheStore.matchesGrid(accountScope, gridCacheKey)) {
                cancelPendingGroupNoticeDigestWritesForAccount(accountScope)
                val _ = groupNoticeDigestCacheStore.clearAccount(accountScope)
                clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope)
            }
        }
        val _ = runCatching { val _ = webViewStorage.refreshStorageSnapshot() }
    }

    fun deleteCustomGrid(key: String) {
        val cleanKey = key.trim().lowercase(Locale.US)
        if (cleanKey.isEmpty()) return
        val existingCustomGrids = prefs.loadCustomGrids()
        val removed = existingCustomGrids.firstOrNull { it.key.trim().lowercase(Locale.US) == cleanKey }
            ?: customGrids.value.firstOrNull { it.key.trim().lowercase(Locale.US) == cleanKey }
        val removedCacheKey = if (removed != null) GridCacheKey.fromGrid(removed) else GridCacheKey.fromIdentity(cleanKey)
        val gridLabel = removed?.label?.takeIf { it.isNotBlank() } ?: resolveGridDisplayLabel(removedCacheKey)
        val removingLabel = cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_REMOVE_RUNNING), gridLabel)
        if (!cacheOperationCoordinator.tryBegin(removingLabel)) return

        try {
            val existingSavedAccounts = prefs.loadSavedAccounts()
            val wasSelectedGrid = prefs.gridKey.trim().lowercase(Locale.US) == cleanKey
            val currentRetained = retainedGrid
            val retainedMatchesKey = currentRetained != null &&
                currentRetained.key.trim().lowercase(Locale.ROOT) == cleanKey
            val retainedMatchesDeleted = currentRetained != null && (
                retainedMatchesKey ||
                    GridCacheKey.fromGrid(currentRetained) == removedCacheKey
                )
            val wasActiveGrid = wasSelectedGrid ||
                activeGridCacheKey.value == removedCacheKey ||
                prefs.activeGridCacheKey == removedCacheKey ||
                retainedMatchesDeleted
            val updated = prefs.removeCustomGrid(key)
            val remainingSavedAccounts = prefs.loadSavedAccounts()
            val removedCacheKeyInUse = updated.any { GridCacheKey.fromGrid(it) == removedCacheKey } ||
                Grid.ALL.any { GridCacheKey.fromGrid(it) == removedCacheKey }
            val affectedScopes = LinkedHashSet<String>()
            val legacyChatKeysByScope = LinkedHashMap<String, String>()
            for (profile in existingSavedAccounts) {
                val profileGrid = profile.gridKey.trim().lowercase(Locale.US)
                val removedProfile = if (removedCacheKeyInUse) {
                    profileGrid == cleanKey && cleanKey != removedCacheKey
                } else {
                    profileGrid == cleanKey || prefs.canonicalGridCacheKey(profileGrid, existingCustomGrids) == removedCacheKey
                }
                if (removedProfile) {
                    val accountScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName, existingCustomGrids)
                    val _ = affectedScopes.add(accountScope)
                    val cleanGrid = profile.gridKey.trim()
                    val cleanName = profile.residentName.trim()
                    if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
                        legacyChatKeysByScope[accountScope] = "${cleanGrid}_$cleanName"
                    }
                }
            }
            val survivingScopes = remainingSavedAccounts.mapTo(LinkedHashSet()) { profile ->
                prefs.canonicalAccountScope(profile.gridKey, profile.residentName, updated)
            }
            val exclusiveScopesToPurge = if (removedCacheKeyInUse) {
                affectedScopes - survivingScopes
            } else {
                affectedScopes
            }
            if (retainedMatchesKey || (!removedCacheKeyInUse && retainedMatchesDeleted)) {
                retainedGrid = null
            }
            if (!removedCacheKeyInUse) {
                val _ = EventReminderScheduler.cancelRemindersForGrid(
                    context = app,
                    gridScope = removedCacheKey,
                    additionalScopes = setOf(cleanKey, GridCacheKey.fromIdentity(cleanKey)),
                )
                eventReadyKitCoordinator.cancelQueuedForGridScopes(
                    setOf(removedCacheKey, cleanKey, GridCacheKey.fromIdentity(cleanKey)),
                )
            } else {
                val aliasScopes = buildSet {
                    if (cleanKey != removedCacheKey) add(cleanKey)
                    val keyScope = GridCacheKey.fromIdentity(cleanKey)
                    if (keyScope != removedCacheKey) add(keyScope)
                }
                if (aliasScopes.isNotEmpty()) {
                    val _ = EventReminderScheduler.cancelRemindersForGrid(
                        context = app,
                        gridScope = aliasScopes.first(),
                        additionalScopes = aliasScopes.drop(1).toSet(),
                    )
                    eventReadyKitCoordinator.cancelQueuedForGridScopes(aliasScopes)
                }
            }
            customGrids.value = updated
            savedAccounts.value = remainingSavedAccounts
            refreshActiveGrid()
            savedPasswordCount.value = prefs.savedPasswordCount()
            cachedFavoritesRevision.value += 1L
            if (wasSelectedGrid || (!removedCacheKeyInUse && wasActiveGrid)) {
                reloadGridScopedPrefs(prefs.activeGridCacheKey, prefs.gridKey)
            }

            // Tracked (Publish #665): awaitGridCacheIdle must not return
            // before this job even starts -- an untracked launch left the
            // mutex free, so idle waiters raced the profile deletion.
            val job = scope.launch(Dispatchers.IO) {
                cacheOperationCoordinator.runAcquired(
                    failureFallback =
                    cacheOperationMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CACHE_OPERATION_REMOVE_FAILED), gridLabel),
                ) {
                    if (!removedCacheKeyInUse || exclusiveScopesToPurge.isNotEmpty()) {
                        gridCacheMutex.withLock {
                            if (removedCacheKeyInUse) {
                                for (accountScope in exclusiveScopesToPurge) {
                                    cancelPendingAppSearchSyncsForAccount(accountScope)
                                    val _ = appSearchIndexManager.clearAccount(accountScope)
                                    cancelPendingLookbookWritesForAccount(accountScope)
                                    val _ = outfitLookbookStore.clearAccount(accountScope)
                                    val _ = snapshotJournalStore.clearAccount(accountScope)
                                    val _ = spatialPinStore.clearAccount(accountScope)
                                    val _ = trackJournalStore.clearAccount(accountScope)
                                    parcelAudio.clearInMemoryTrackJournalIfAccountMatches(accountScope)
                                    val _ = offlineOutboxStore.clearAccount(accountScope)
                                    chatLogStore.clear(accountScope, legacyChatKeysByScope[accountScope])
                                    lindenLedger.clearAccount(accountScope)
                                    performanceDeckController.clearAccount(accountScope)
                                    landWatchdog.clearAccount(accountScope)
                                    notecardDraftStore.clearAccount(accountScope)
                                    hopItineraryController.clearAccount(accountScope)
                                    studioBuildSyncManifestStore.clearAccount(accountScope)
                                    cancelPendingInventorySnapshotWritesForAccount(accountScope)
                                    offlineInventorySnapshotStore.clearAccount(accountScope)
                                    cancelPendingGroupNoticeDigestWritesForAccount(accountScope)
                                    val _ = groupNoticeDigestCacheStore.clearAccount(accountScope)
                                    clearInMemoryGroupNoticeDigestIfAccountMatches(accountScope)
                                }
                                refreshOutfitLookbookState()
                            } else {
                                val isActiveCache = wasActiveGrid ||
                                    removedCacheKey == caches.activeGridKey() ||
                                    removedCacheKey == activeGridCacheKey.value ||
                                    removedCacheKey == prefs.activeGridCacheKey
                                if (isActiveCache) {
                                    switchActiveGridCacheLocked(Grid.AGNI)
                                }
                                purgeUnusedGridStorageLocked(
                                    gridCacheKey = removedCacheKey,
                                    exclusiveScopesToPurge = exclusiveScopesToPurge,
                                    legacyGridKey = cleanKey,
                                    clearDiskCache = { caches.clearGrid(removedCacheKey) },
                                )
                            }
                            publishCacheOverview(caches.overview())
                        }
                    }
                    "Removed $gridLabel."
                }
            }
            cacheOperationCoordinator.bindCompletion(job)
            trackGridCacheJob(job)
        } catch (t: Throwable) {
            cacheOperationCoordinator.abortBegin()
            throw t
        }
    }

    fun setActiveBeacon(beacon: WorldBeacon?) {
        activeBeacon.value = beacon
    }

    fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
        renderDebugFilter.value = transform(renderDebugFilter.value)
    }

    fun setBeaconCategoryEnabled(category: BeaconCategory, enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.withBeaconCategory(category, enabled)
    }

    fun setHighlightTransparent(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(highlightTransparent = enabled)
    }

    fun setShowWireframe(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(showWireframe = enabled)
    }

    fun setShowPhysicsShapes(enabled: Boolean) {
        renderDebugFilter.value = renderDebugFilter.value.copy(showPhysicsShapes = enabled)
    }

    fun setPhysicsOverlayRangeMeters(rangeMeters: Float) {
        val clamped = rangeMeters.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_RANGE_METERS,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayRangeMeters = clamped)
    }

    fun setPhysicsOverlayOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(
            RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY,
            RenderDebugFilter.MAX_PHYSICS_OVERLAY_OPACITY,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(physicsOverlayOpacity = clamped)
    }

    fun setBeaconRangeMeters(rangeMeters: Float) {
        val clamped = rangeMeters.coerceIn(
            RenderDebugFilter.MIN_BEACON_RANGE_METERS,
            RenderDebugFilter.MAX_BEACON_RANGE_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(beaconRangeMeters = clamped)
    }

    fun setBeaconWidthMeters(widthMeters: Float) {
        val clamped = widthMeters.coerceIn(
            RenderDebugFilter.MIN_BEACON_WIDTH_METERS,
            RenderDebugFilter.MAX_BEACON_WIDTH_METERS,
        )
        renderDebugFilter.value = renderDebugFilter.value.copy(beaconWidthMeters = clamped)
    }

    fun clearDiagnosticOverlays() {
        renderDebugFilter.value = renderDebugFilter.value.clearDiagnosticOverlays()
    }

    fun setQuickTouchEnabled(enabled: Boolean) {
        prefs.quickTouchEnabled = enabled
        quickTouchEnabled.value = enabled
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) = hapticsController.setHapticFeedbackEnabled(enabled)
    fun setWorldHapticsEnabled(enabled: Boolean) = hapticsController.setWorldHapticsEnabled(enabled)
    fun setGamepadRumbleEnabled(enabled: Boolean) = hapticsController.setGamepadRumbleEnabled(enabled)
    fun setWorldHapticsIntensity(intensity: Float) = hapticsController.setWorldHapticsIntensity(intensity)
    fun setWorldHapticsQuietMode(enabled: Boolean) = hapticsController.setWorldHapticsQuietMode(enabled)
    fun setMusicBeatHapticsEnabled(enabled: Boolean) = hapticsController.setMusicBeatHapticsEnabled(enabled)
    fun setMusicBeatHapticsIntensity(intensity: Float) = hapticsController.setMusicBeatHapticsIntensity(intensity)

    fun setReduceMotionEnabled(enabled: Boolean) {
        prefs.reduceMotionEnabled = enabled
        reduceMotionEnabled.value = enabled
    }

    fun setDeveloperModeEnabled(enabled: Boolean) {
        prefs.developerModeEnabled = enabled
        developerModeEnabled.value = enabled
        bugReporter.recordBreadcrumb("settings", "3D diagnostic HUD ${if (enabled) "enabled" else "disabled"}")
    }

    fun setKeypadModeOverrideEnabled(enabled: Boolean) {
        prefs.keypadModeOverrideEnabled = enabled
        keypadModeOverrideEnabled.value = enabled
        bugReporter.recordBreadcrumb("settings", "Keypad mode override ${if (enabled) "enabled" else "disabled"}")
    }

    fun setPerformanceMonitorEnabled(enabled: Boolean) {
        prefs.performanceMonitorEnabled = enabled
        performanceMonitorEnabled.value = enabled
        _hudClusterVisibility.update { it.copy(performanceMonitorEnabled = enabled) }
        bugReporter.recordBreadcrumb("settings", "Performance monitor overlay ${if (enabled) "enabled" else "disabled"}")
    }

    fun setShowRenderStats(enabled: Boolean) {
        prefs.showRenderStats = enabled
        showRenderStats.value = enabled
        _hudClusterVisibility.update { it.copy(showRenderStats = enabled) }
        bugReporter.recordBreadcrumb("settings", "Render stats HUD ${if (enabled) "shown" else "hidden"}")
    }

    fun setShowLagMeter(enabled: Boolean) {
        prefs.showLagMeter = enabled
        showLagMeter.value = enabled
        _hudClusterVisibility.update { it.copy(showLagMeter = enabled) }
        bugReporter.recordBreadcrumb("settings", "Lag Meter HUD ${if (enabled) "shown" else "hidden"}")
    }

    fun setTelemetryVerbosity(verbosity: TelemetryVerbosity) {
        prefs.telemetryVerbosity = verbosity
        telemetryVerbosity.value = verbosity
        bugReporter.recordBreadcrumb("settings", "Telemetry verbosity set to ${verbosity.storageKey}")
    }

    fun setMouselookSelfVisibility(mode: MouselookSelfVisibility) {
        prefs.mouselookSelfVisibility = mode
        mouselookSelfVisibility.value = mode
        hideSelfInMouselook.value = mode != MouselookSelfVisibility.SHOW_ALL
        renderDebugFilter.value = renderDebugFilter.value.copy(mouselookSelfVisibility = mode)
    }

    fun setShowHudsInMouselook(enabled: Boolean) {
        prefs.showHudsInMouselook = enabled
        showHudsInMouselook.value = enabled
    }

    /**
     * Batch-requests missing object properties and resident names for up to [maxRequests]
     * unnamed in-sight objects and briefly waits up to [timeoutMs] for replies so the
     * self-diagnostic export can label scene entities accurately.
     */
    suspend fun resolveNamesForObjects(
        requests: List<Pair<Long, UUID?>>,
        maxRequests: Int = 100,
        timeoutMs: Long = 1200L,
    ) {
        if (requests.isEmpty()) return
        val capped = requests.distinctBy { it.first }.take(maxRequests)
        val trackedObjects = ArrayList<Pair<Long, UUID?>>(capped.size)
        val trackedAgents = HashSet<UUID>()
        for ((localId, fullId) in capped) {
            val simObj = session.scene.get(localId)
            if (simObj?.isAvatar == true) {
                val avId = fullId ?: simObj.fullId
                if (avId != null && trackedAgents.add(avId)) {
                    session.requestAgentName(avId)
                }
            } else {
                session.requestObjectProperties(localId, fullId)
                trackedObjects += localId to (fullId ?: simObj?.fullId)
                val ownerId = simObj?.ownerId
                if (ownerId != null && (ownerId.mostSignificantBits != 0L || ownerId.leastSignificantBits != 0L)) {
                    if (trackedAgents.add(ownerId)) {
                        session.requestAgentName(ownerId)
                    }
                }
            }
        }
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (System.currentTimeMillis() < deadline) {
            val allObjsResolved = trackedObjects.all { (id, uuid) ->
                val props = session.objectPropertiesFor(id, uuid)
                !props?.name.isNullOrBlank() || (uuid != null && !session.knownName(uuid).isNullOrBlank())
            }
            val allAgentsResolved = trackedAgents.all { !session.knownName(it).isNullOrBlank() }
            if (allObjsResolved && allAgentsResolved) break
            kotlinx.coroutines.delay(150L)
        }
    }

    fun addCameraBookmark(bookmark: CameraBookmark) {
        val updated = cameraBookmarks.updateAndGet { list ->
            CameraBookmarkCodec.addOrReplace(list, bookmark)
        }
        prefs.saveCameraBookmarks(updated)
    }

    fun removeCameraBookmark(name: String) {
        val updated = cameraBookmarks.updateAndGet { list ->
            list.filterNot { it.name == name }
        }
        prefs.saveCameraBookmarks(updated)
    }

    fun addCameraRail(rail: CameraRail) {
        if (!rail.isValid) return
        val updated = cameraRails.updateAndGet { list ->
            val filtered = list.filterNot { it.id == rail.id }
            (filtered + rail).takeLast(CameraRail.MAX_SAVED_RAILS)
        }
        prefs.saveCameraRails(updated)
    }

    fun removeCameraRail(id: String) {
        val updated = cameraRails.updateAndGet { list ->
            list.filterNot { it.id == id }
        }
        prefs.saveCameraRails(updated)
    }

    fun updateInputConfig(newConfig: InputConfig) {
        prefs.inputConfigRaw = newConfig.serialize()
        worldInput.updateConfig(newConfig)
    }

    // ---- Categorized Settings Backup, Restore & Scoped Reset (delegated to ViewerHostSettingsBackupController) ----

    /**
     * Resyncs every [Prefs]-backed [MutableStateFlow], [WorldInputController], [AssetCacheManager],
     * [app.linkpoint.core.model.DisplayNameFormat], [LayoutPackStateController], [AutoBugReporter],
     * [McpPolicyController], and [AssetBlacklistStore] immediately after a settings restore or reset,
     * without requiring an app restart or touching Keystore secrets / disk caches.
     */
    fun reloadPreferencesFromStore() = settingsBackupController.reloadPreferencesFromStore()

    /** Serializes allowlisted non-secret settings for [categories] into a versioned JSON backup. */
    fun exportSettingsBackupJson(
        categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    ): String = settingsBackupController.exportSettingsBackupJson(categories)

    /**
     * Imports only [selectedCategories] from [document], resyncs all live flows immediately, and
     * returns a [SettingsImportResult] with an in-memory rollback snapshot.
     */
    fun importSettingsBackup(
        document: SettingsBackupDocument,
        selectedCategories: Set<SettingsCategory>,
    ): SettingsImportResult = settingsBackupController.importSettingsBackup(document, selectedCategories)

    /**
     * Resets all allowlisted settings in [categories] to defaults, resyncs live flows immediately,
     * and returns an in-memory [SettingsRollbackSnapshot] for Undo.
     */
    fun resetSettingsCategories(categories: Set<SettingsCategory>): SettingsRollbackSnapshot = settingsBackupController.resetSettingsCategories(categories)

    /** Reverts a prior reset or import using [snapshot] and resyncs all live flows immediately. */
    fun restoreSettingsRollback(snapshot: SettingsRollbackSnapshot) = settingsBackupController.restoreSettingsRollback(snapshot)

    fun saveContact(c: Contact) {
        val list = contacts.value.filterNot { it.id == c.id } + c
        contacts.value = list
        prefs.saveContacts(list)
    }

    fun deleteContact(id: String) {
        val list = contacts.value.filterNot { it.id == id }
        contacts.value = list
        prefs.saveContacts(list)
    }

    /**
     * Scans all currently loaded 3D meshes, sculpts, and scene objects for reversed normals,
     * inverted UV coordinates, and negative scaling issues.
     */
    fun scanLoaded3DMeshes(
        includePrimsAndAvatar: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): SceneMeshScanSummary {
        if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
        val propsByUuid = session.objectProperties.value
        val sceneObjects = session.scene.snapshot()
        val namesByLocalId = HashMap<Long, String>()
        for (obj in sceneObjects) {
            if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
            val name = obj.fullId?.let { propsByUuid[it]?.name }?.takeIf { it.isNotBlank() }
            if (name != null) {
                namesByLocalId[obj.localId] = name
            }
        }
        val constrained = deviceTier == DeviceTier.CONSTRAINED
        val summary = MeshAssetDiagnostics.scanSceneAndLoadedAssets(
            scene = session.scene,
            meshFetcher = meshes,
            sculptFetcher = sculpts,
            objectNames = namesByLocalId,
            includePrimsAndAvatar = includePrimsAndAvatar,
            sceneObjects = sceneObjects,
            maxPrimScans = if (constrained) MESH_SCAN_MAX_PRIMS_CONSTRAINED else Int.MAX_VALUE,
            maxReports = if (constrained) MESH_SCAN_MAX_REPORTS_CONSTRAINED else Int.MAX_VALUE,
            isCancelled = isCancelled,
        )
        bugReporter.recordBreadcrumb(
            "mesh_scan",
            "Scanned ${summary.totalAssetsScanned} 3D assets: ${summary.flaggedCount} flagged " +
                "(revNormals=${summary.reversedNormalsCount}, invUV=${summary.invertedUvsCount}, negScale=${summary.negativeScalingCount})",
        )
        return summary
    }

    data class CapturedWorldSceneBundle(
        val sceneReportMarkdown: String = "",
        val sceneReportJson: String = "",
        val sceneObjectCount: Int = 0,
        val sceneDrawnCount: Int = 0,
        val snapshot: CapturedSnapshot? = null,
    )

    /** Live hook registered by [WorldScreen] while mounted to capture the active Filament scene + SurfaceView snapshot. */
    @Volatile
    var activeWorldCaptureHook: (suspend (includeScene: Boolean, includeSnapshot: Boolean, resolveMissingNames: Boolean) -> CapturedWorldSceneBundle?)? = null

    /** Most recently captured live viewport snapshot from Phototools or 3D Diagnostics, reusable across tabs. */
    val lastCapturedSnapshot = MutableStateFlow<CapturedSnapshot?>(null)

    fun updateCachedViewportSnapshot(snapshot: CapturedSnapshot?) {
        if (snapshot != null) {
            lastCapturedSnapshot.value = snapshot
        }
    }

    fun hasActiveWorldViewport(): Boolean = appInForeground.value && activeWorldCaptureHook != null

    /**
     * Captures the full 3D scene report (every object/avatar/attachment/shader/filter in the active
     * region) and, if requested, the current 2D viewport snapshot for inclusion in a bug report.
     * Falls back gracefully to [session.scene] when called from `More -> Diagnostics` while logged in.
     */
    suspend fun captureFullSceneForBugReport(
        includeScene: Boolean = true,
        includeSnapshot: Boolean = true,
        resolveMissingNames: Boolean = true,
        snapshotOverride: CapturedSnapshot? = null,
    ): CapturedWorldSceneBundle {
        val needLiveSnapshot = includeSnapshot && snapshotOverride == null
        val liveBundle = try {
            activeWorldCaptureHook?.invoke(includeScene, needLiveSnapshot, resolveMissingNames)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val _ = runCatching {
                android.util.Log.w(
                    "ViewerHost",
                    "Failed to capture live world scene for bug report (includeScene=$includeScene, includeSnapshot=$needLiveSnapshot); falling back: ${t.message ?: t::class.java.simpleName}",
                    t,
                )
            }
            null
        }
        if (liveBundle?.snapshot != null) {
            lastCapturedSnapshot.value = liveBundle.snapshot
        }
        if (liveBundle != null) {
            return liveBundle.copy(
                snapshot = when {
                    !includeSnapshot -> null
                    snapshotOverride != null -> snapshotOverride
                    else -> liveBundle.snapshot ?: lastCapturedSnapshot.value
                },
            )
        }

        val fallbackSnap = if (includeSnapshot) snapshotOverride ?: lastCapturedSnapshot.value else null
        if (!includeScene) {
            return CapturedWorldSceneBundle(snapshot = fallbackSnap)
        }

        val allObjects = session.scene.snapshot()
        if (allObjects.isEmpty()) {
            return CapturedWorldSceneBundle(snapshot = fallbackSnap)
        }

        if (resolveMissingNames) {
            val missing = allObjects.asSequence()
                .filter { obj ->
                    val name = session.objectPropertiesFor(obj.localId, obj.fullId)?.name
                        ?: obj.fullId?.let { session.knownName(it) }
                    name.isNullOrBlank() && !(obj.isAvatar && obj.fullId == null)
                }
                .map { it.localId to it.fullId }
                .distinctBy { it.first }
                .take(300)
                .toList()
            if (missing.isNotEmpty()) {
                val _ = runCatching { resolveNamesForObjects(missing, maxRequests = 300, timeoutMs = 1200L) }
            }
        }

        val byId = allObjects.associateBy { it.localId }
        val selfUuid = session.selfId
        val selfAv = selfUuid?.let { id -> allObjects.firstOrNull { it.isAvatar && it.fullId == id } }
        val selfAvPos = selfAv?.position ?: Vec3(128f, 128f, 25f)
        val eye = selfAvPos + Vec3(0f, -3f, 1.5f)
        val forward = Vec3(0f, 1f, 0f)
        var avatarsCount = 0
        var attachmentsCount = 0
        val diagObjects = allObjects.map { o ->
            val attachRoot = if (!o.isAvatar) session.scene.attachmentRoot(o) else null
            val ownerAv = attachRoot?.let { byId[it.parentId]?.takeIf { p -> p.isAvatar } }
            val isHud = attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)
            if (o.isAvatar) avatarsCount++
            if (attachRoot != null && !isHud) attachmentsCount++
            val wt = session.scene.worldTransform(o) ?: (o.position to o.rotation)
            val center = wt.first
            val rot = wt.second
            val scale = if (o.isAvatar) Vec3(1f, 1f, 1f) else o.scale
            val halfExtents = Vec3(
                kotlin.math.max(0.05f, kotlin.math.abs(scale.x) * 0.5f),
                kotlin.math.max(0.05f, kotlin.math.abs(scale.y) * 0.5f),
                kotlin.math.max(0.05f, kotlin.math.abs(scale.z) * 0.5f),
            )
            val radius = halfExtents.length().coerceAtLeast(0.05f)
            val coverage = SceneDiagnosticsAnalyzer.estimateScreenCoverage(
                eye = eye,
                forward = forward,
                fovYDegrees = 60f,
                center = center,
                radius = radius,
                halfExtents = halfExtents,
                worldRot = rot,
            )
            val isSelfAv = o.isAvatar && o.localId == selfAv?.localId
            val isSelfAtt = attachRoot != null && ownerAv?.localId == selfAv?.localId
            val category = when {
                o.isAvatar -> if (isSelfAv) SceneObjectCategory.SELF_AVATAR else SceneObjectCategory.OTHER_AVATAR
                attachRoot != null -> if (isSelfAtt || isHud) SceneObjectCategory.SELF_ATTACHMENT else SceneObjectCategory.OTHER_ATTACHMENT
                o.particles != null && o.sculpt == null -> SceneObjectCategory.PARTICLE_EMITTER
                o.sculpt?.kind == SculptKind.SCULPT -> SceneObjectCategory.WORLD_SCULPT
                o.sculpt?.kind == SculptKind.MESH -> SceneObjectCategory.WORLD_MESH
                else -> SceneObjectCategory.WORLD_PRIM
            }
            val attachmentPointName = attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
            val geomKind = when {
                o.isAvatar -> "AvatarBody"
                o.sculpt?.kind == SculptKind.MESH -> "LLMesh"
                o.sculpt != null -> "Sculpt"
                else -> "Prim"
            }
            val rawSimName = session.objectPropertiesFor(o.localId, o.fullId)?.name?.takeIf { it.isNotBlank() }
                ?: o.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            val ownerName = ownerAv?.fullId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
                ?: o.ownerId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
            val displayName = SceneDiagnosticsAnalyzer.buildAutoDisplayName(
                localId = o.localId,
                rawSimName = rawSimName,
                hoverText = o.text,
                category = category,
                attachmentPointName = attachmentPointName,
                ownerName = ownerName,
                geometryKind = geomKind,
                params = o.params,
            )
            val facesDiag = o.textures?.let { te ->
                (listOf(0) + te.explicitFaces.sorted()).distinct().map { fi ->
                    val app = te.face(fi)
                    val rgba = app.color
                    DrawnFaceDiagnostics(
                        faceIndex = fi,
                        shaderPath = "scene_cache",
                        hidden = false,
                        colorR = rgba.getOrElse(0) { 1f },
                        colorG = rgba.getOrElse(1) { 1f },
                        colorB = rgba.getOrElse(2) { 1f },
                        alpha = rgba.getOrElse(3) { 1f },
                        fullbright = app.fullbright,
                        glow = app.glow,
                        repeatU = app.repeatU,
                        repeatV = app.repeatV,
                        textureId = if (app.hasTexture) app.textureId.toString() else null,
                        textureState = if (app.hasTexture) "cached" else "none",
                        isBom = false,
                        pbrAlphaMode = null,
                        isInvisibleTexUuid = false,
                    )
                }
            }.orEmpty()
            val renderState = if (isHud) "HUD_ATTACHMENT" else "SCENE_CACHE"
            val (labels, suspectScore) = SceneDiagnosticsAnalyzer.classifyLabels(
                category = category,
                renderState = renderState,
                scale = scale,
                boundingRadius = radius,
                coverage = coverage,
                rawSimName = rawSimName,
                skinningMode = if (o.isAvatar) "Avatar" else "Static",
                geometryKind = geomKind,
                meshAnomalySummary = null,
                faces = facesDiag,
                pcode = o.pcode,
            )
            SceneObjectDiagnostics(
                localId = o.localId,
                fullId = o.fullId?.toString(),
                displayName = displayName,
                rawSimName = rawSimName,
                hoverText = o.text,
                category = category,
                renderState = renderState,
                ownerAvatarId = ownerAv?.localId,
                ownerName = ownerName,
                attachmentPointName = attachmentPointName,
                worldPos = center,
                worldRot = rot,
                scale = scale,
                boundingRadius = radius,
                distanceMeters = coverage.distanceMeters,
                screenFillPercent = coverage.screenFillPercent,
                inFrustum = true,
                cameraInsideBounds = coverage.cameraInsideBounds,
                geometryKind = geomKind,
                assetId = o.sculpt?.assetId?.toString(),
                lod = null,
                skinningMode = if (o.isAvatar) "Avatar" else "Static",
                meshAnomalySummary = null,
                labels = labels,
                suspectScore = suspectScore,
                faces = facesDiag,
            )
        }.sortedWith(
            compareByDescending<SceneObjectDiagnostics> { it.suspectScore }
                .thenBy { it.distanceMeters },
        )

        val region = session.region.value
        val snapshotObj = SceneDiagnosticsSnapshot(
            timestampMs = System.currentTimeMillis(),
            regionName = region?.name ?: "Unknown Region",
            cameraEye = eye,
            cameraLookAt = selfAvPos,
            cameraMode = "Scene Cache",
            fovDegrees = 60f,
            drawDistanceMeters = drawDistanceMeters.value,
            waterHeight = region?.waterHeight ?: 20f,
            filter = RenderDebugFilter(mouselookSelfVisibility = mouselookSelfVisibility.value),
            drawnCount = 0,
            inSightTotalCount = diagObjects.size,
            regionObjectCount = allObjects.size,
            avatarsCount = avatarsCount,
            attachmentsCount = attachmentsCount,
            particlesCount = diagObjects.count { it.category == SceneObjectCategory.PARTICLE_EMITTER },
            lightsCount = 0,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = true,
            terrainActive = true,
            waterActive = true,
            materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList()),
            objects = diagObjects,
            assetTelemetry = assetPipelineTelemetrySnapshot(),
            networkTelemetry = networkTelemetrySnapshot(),
            streamerStats = textureStreamerTelemetrySnapshot(),
            simTelemetry = session.simTelemetry.value.takeIf { it.hasLiveSample },
            avatarComplexity = avatarComplexitySummarySnapshot(),
        )
        return CapturedWorldSceneBundle(
            sceneReportMarkdown = SceneDiagnosticsFormatter.toFullSceneMarkdown(snapshotObj),
            sceneReportJson = SceneDiagnosticsFormatter.toJson(snapshotObj),
            sceneObjectCount = allObjects.size,
            sceneDrawnCount = 0,
            snapshot = fallbackSnap,
        )
    }

    /** Compute an on-demand snapshot of texture, mesh, material, and sculpt cache/HTTP/decode telemetry. */
    fun assetPipelineTelemetrySnapshot(): AssetPipelineTelemetry = AssetPipelineTelemetry(
        textures = textures.telemetrySnapshot(),
        meshes = meshes.telemetrySnapshot(),
        materials = materials.telemetrySnapshot(),
        sculpts = sculpts.telemetrySnapshot(),
        texturePreloadPending = textures.preloadPending,
    )

    /** Compute an immutable snapshot of nearby and self Avatar Rendering Cost (ARC) telemetry. */
    fun avatarComplexitySummarySnapshot(): AvatarComplexitySummary? = AvatarComplexitySummary.fromReports(
        nearbyReports = _nearbyAvatarComplexity.value,
        selfReport = _selfAvatarComplexity.value,
        maxComplexityLimit = maxAvatarComplexity.value,
    )

    /** Compute an on-demand snapshot of shared texture streamer queue depth and GPU staging counts. */
    fun textureStreamerTelemetrySnapshot(): TextureStreamerTelemetry = sharedRenderPool.stats().let { st ->
        TextureStreamerTelemetry(
            queuedCount = st.streamingQueued,
            activeCount = st.streamingActive,
            readyForGpuCount = st.readyForGpuCount,
            readyForGpuBytes = st.readyForGpuBytes,
            asyncStreamsCompleted = st.asyncStreamsCompleted,
            asyncPrefetchesCompleted = st.asyncPrefetchesCompleted,
            failedStreams = st.failedStreams,
            workerPoolCoreSize = st.workerPoolCoreSize,
            workerPoolMaxSize = st.workerPoolMaxSize,
        )
    }

    /** Compute an on-demand snapshot of UDP circuit bandwidth, loss, and EventQueue poll latency. */
    fun networkTelemetrySnapshot(): NetworkTelemetry? = session.networkTelemetrySnapshot()

    fun registerActiveRenderEngine(engine: WorldRenderEngine) {
        activeRenderEngineRegistry.register(engine)
    }

    fun registerActiveRenderEngine(engine: RenderMemoryTrimmable) {
        activeRenderEngineRegistry.register(engine)
    }

    fun unregisterActiveRenderEngine(engine: WorldRenderEngine) {
        activeRenderEngineRegistry.unregister(engine)
    }

    fun unregisterActiveRenderEngine(engine: RenderMemoryTrimmable) {
        activeRenderEngineRegistry.unregister(engine)
    }

    /** Returns the active 3D renderer's current camera eye position in region coordinates, or `null` if unavailable. */
    fun currentCameraEyePosition(): Vec3? = activeRenderEngineRegistry.currentCameraEyePosition()

    /** Returns the active mounted [WorldRenderEngine] if any, for live diagnostics capture. */
    fun currentActiveWorldRenderEngine(): WorldRenderEngine? = _activeWorldRenderEngine.value ?: activeRenderEngineRegistry.currentWorldRenderEngine()

    /**
     * Release evictable decoded asset buffers from JVM heap under Android memory pressure.
     * Raw assets remain persisted in [caches] so visible assets reload without re-downloading.
     */
    fun trimMemory(aggressive: Boolean) {
        trimMemory(if (aggressive) MemoryTrimTier.AGGRESSIVE else MemoryTrimTier.NORMAL)
    }

    /**
     * Release evictable CPU and GPU caches according to [tier] without clearing disk caches.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val aggressive = tier.isAggressive
        if (aggressive && (!_worldTabActive.value || !appInForeground.value)) {
            _releaseParkedWorldSignal.value += 1L
        }
        streamingCache.clearMemoryCache()
        mapTileLoader.clearMemoryCache()
        textures.trimMemory()
        sculpts.trimMemory()
        animations.trimMemory()
        sharedRenderPool.trimMemory(aggressive)
        TerrainComposition.clearNoiseCache()
        WorldPicker.trimMemory(aggressive)
        DynamicCubemap.trimMemory(aggressive)
        soundController.trimMemory(aggressive)
        lastCapturedSnapshot.value = null
        backgroundCache.trimMemory(aggressive)
        activeRenderEngineRegistry.dispatchTrimMemory(tier)
        activeExoPlayerRegistry.dispatchTrimMemory(tier)
        _dressingRoomTrimEvent.value = MemoryTrimEvent(
            sequence = _dressingRoomTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _bulkUploadTrimEvent.value = MemoryTrimEvent(
            sequence = _bulkUploadTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _oxpBackupTrimEvent.value = MemoryTrimEvent(
            sequence = _oxpBackupTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _poserCaptureTrimEvent.value = MemoryTrimEvent(
            sequence = _poserCaptureTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _snapshotPreviewTrimEvent.value = MemoryTrimEvent(
            sequence = _snapshotPreviewTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _creativeToolTrimEvent.value = MemoryTrimEvent(
            sequence = _creativeToolTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _scriptEditorTrimEvent.value = MemoryTrimEvent(
            sequence = _scriptEditorTrimEvent.value.sequence + 1L,
            tier = tier,
        )
        _mapTileCacheTrimSignal.value += 1L
        _meshScanTrimSignal.value += 1L
        _hudLoupeTrimSignal.value += 1L
        _cameraPassthroughTrimSignal.value += 1L
        session.trimNavigationCaches(tier)
        val _ = session.trimInventoryMemory(aggressive = aggressive)
        val evictedLocalTextures = session.trimLocalTextures(aggressive = aggressive)
        if (evictedLocalTextures.isNotEmpty()) {
            evictLocalTextureIds(evictedLocalTextures)
        }
        chatTranslationController.trimMemory(tier)
        chatIntelligenceController.trimMemory(tier)
        voiceLiveCaptions.trimMemory(tier)
        bugReporter.trimMemory(tier)
        companionSessionManager.trimMemory(tier)
        uiSounds.trimMemory(aggressive = aggressive)
        val _ = scope.launch(Dispatchers.IO) {
            val activeUpload = pendingInboundUpload.value
            val activeStagedPath = (activeUpload as? PendingInboundUpload.StagedImage)?.filePath
            val activeBatchDir = (activeUpload as? PendingInboundUpload.StagedImageBatch)?.batchDirPath
            val _ = InboundShareStager.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeStagedPath,
                keepDirPath = activeBatchDir,
            )
            val _ = BulkUploadSpooler.cleanupStaleDirs(
                cacheDir = app.cacheDir,
                keepDirPath = activeBulkUploadSpoolDirPath,
            )
            val _ = ViewportVideoRecorder.cleanupOrphanClips(cacheDir = app.cacheDir)
            val _ = OfflineColladaExportHelper.cleanupStaleFiles(
                cacheDir = app.cacheDir,
                keepFilePath = activeColladaStagedExportPath,
            )
            val _ = AutoBugReporter.sweepExpiredSharedExports(File(app.cacheDir, "shared"))
            val _ = offlineOutboxStore.sweepOrphanedStagedBuilds()
        }
        if (aggressive) {
            terrainTilePipeline.clear()
            meshes.trimMemory()
            materials.trimMemory()
            legacyMaterials.trimMemory()
            sounds.trimMemory()
            session.settingsAssets.trimMemory()
            session.scene.trimRecentAvatarAnimations()
            cancelAppSearchFriendsSync(resetCache = false)
            scope.launch(Dispatchers.IO) {
                appSearchIndexManager.close()
            }
        }
    }

    // ---- Touch Joystick & Quick-Prefs ----------------------------------------------------------

    fun setMovementControlStyle(style: MovementControlStyle) {
        prefs.movementControlStyle = style
        movementControlStyle.value = style
    }

    fun setJoystickHorizontalMode(mode: JoystickHorizontalMode) {
        prefs.joystickHorizontalMode = mode
        joystickHorizontalMode.value = mode
    }

    fun setThumbstickPlacement(placement: ThumbstickPlacement) {
        prefs.thumbstickPlacement = placement
        thumbstickPlacement.value = placement
    }

    fun setDoubleTapLandAction(action: DoubleTapLandAction) {
        prefs.doubleTapLandAction = action
        doubleTapLandAction.value = action
    }

    fun onMultiHudStateMutated(immediate: Boolean) {
        multiHudPersistence.onMutation(immediate)
        _hudTapMacros.value = multiHudState.hudTapMacros
    }

    fun setHudMacroStripVisible(visible: Boolean) {
        prefs.hudMacroStripVisible = visible
        _hudMacroStripVisible.value = visible
        if (_hudClusterVisibility.value.showMacroStrip != visible) {
            _hudClusterVisibility.update { it.copy(showMacroStrip = visible) }
        }
    }

    fun addHudTapMacro(macro: HudTapMacro): Boolean {
        val added = multiHudState.addHudTapMacro(macro)
        if (added) {
            _hudTapMacros.value = multiHudState.hudTapMacros
            multiHudPersistence.onMutation(immediate = true)
        }
        return added
    }

    fun renameHudTapMacro(macroId: String, newLabel: String): Boolean {
        val renamed = multiHudState.renameHudTapMacro(macroId, newLabel)
        if (renamed) {
            _hudTapMacros.value = multiHudState.hudTapMacros
            multiHudPersistence.onMutation(immediate = true)
        }
        return renamed
    }

    fun reorderHudTapMacro(macroId: String, delta: Int): Boolean {
        val moved = multiHudState.reorderHudTapMacro(macroId, delta)
        if (moved) {
            _hudTapMacros.value = multiHudState.hudTapMacros
            multiHudPersistence.onMutation(immediate = true)
        }
        return moved
    }

    fun deleteHudTapMacro(macroId: String): Boolean {
        val deleted = multiHudState.deleteHudTapMacro(macroId)
        if (deleted) {
            _hudTapMacros.value = multiHudState.hudTapMacros
            multiHudPersistence.onMutation(immediate = true)
        }
        return deleted
    }

    fun triggerHudTapMacroById(macroId: String): HudTapMacroExecutionResult {
        val cleanId = macroId.trim()
        val macro = _hudTapMacros.value.firstOrNull { it.id == cleanId }
            ?: return HudTapMacroExecutionResult(
                succeeded = false,
                message = "HUD macro '$cleanId' was not found.",
            )
        return triggerHudTapMacro(macro)
    }

    fun triggerHudTapMacroByName(macroName: String): HudTapMacroExecutionResult {
        val cleanName = macroName.trim()
        val macro = _hudTapMacros.value.firstOrNull { it.label.equals(cleanName, ignoreCase = true) }
            ?: return HudTapMacroExecutionResult(
                succeeded = false,
                message = "HUD macro '$cleanName' was not found.",
            )
        return triggerHudTapMacro(macro)
    }

    fun triggerHudTapMacro(macro: HudTapMacro): HudTapMacroExecutionResult {
        if (session.state.value != ConnectionState.CONNECTED) {
            return HudTapMacroExecutionResult(
                succeeded = false,
                message = "Not connected to a region.",
            )
        }
        val ownLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
            ?: return HudTapMacroExecutionResult(
                succeeded = false,
                message = "Avatar is not rezzed in the current region yet.",
            )
        val rlvaOn = rlvaEnabled.value
        val resolution = HudTapMacroResolver.resolve(
            macro = macro,
            scene = session.scene,
            ownLocalId = ownLocalId,
            knownName = session::knownName,
            canShowHud = { !rlvaOn || session.rlva.canShowHud() },
            canTouchHud = { hudFullId -> !rlvaOn || session.rlva.canTouchHud(hudFullId) },
        )
        return when (resolution) {
            is HudTapMacroResolution.BlockedByRlva -> HudTapMacroExecutionResult(
                succeeded = false,
                message = if (resolution.hudHidden) {
                    "HUD taps are blocked by active RLVa @showhud restriction."
                } else {
                    "HUD touch is blocked by active RLVa @touchhud restriction."
                },
                isRlvaBlocked = true,
            )

            is HudTapMacroResolution.HudNotWorn -> HudTapMacroExecutionResult(
                succeeded = false,
                message = "Target HUD '${resolution.hudLabel}' is not currently worn.",
            )

            is HudTapMacroResolution.ChildPrimNotFound -> HudTapMacroExecutionResult(
                succeeded = false,
                message = "Target button for macro '${resolution.macroLabel}' was not found on the worn HUD.",
            )

            is HudTapMacroResolution.Resolved -> {
                val started = runCatching {
                    session.beginTouchObject(
                        localId = resolution.targetLocalId,
                        faceIndex = resolution.faceIndex,
                        position = resolution.hitPosition,
                        uv = resolution.uv,
                        st = resolution.st,
                        normal = resolution.normal,
                        binormal = resolution.binormal,
                    )
                }.getOrDefault(false)
                if (!started) {
                    return HudTapMacroExecutionResult(
                        succeeded = false,
                        message = "Failed to send touch event for macro '${macro.label}'.",
                    )
                }
                val _ = runCatching {
                    session.endTouchObject(
                        localId = resolution.targetLocalId,
                        faceIndex = resolution.faceIndex,
                        position = resolution.hitPosition,
                        uv = resolution.uv,
                        st = resolution.st,
                        normal = resolution.normal,
                        binormal = resolution.binormal,
                    )
                }
                HudTapMacroExecutionResult(
                    succeeded = true,
                    message = "Triggered HUD macro '${macro.label}'.",
                )
            }
        }
    }

    fun updateHudOverlayLayoutSettings(
        transform: (HudOverlayLayoutSettings) -> HudOverlayLayoutSettings,
    ) {
        val next = transform(hudOverlayLayoutSettings.value).normalized()
        if (next == hudOverlayLayoutSettings.value) return
        prefs.hudOverlayLayoutSettings = next
        hudOverlayLayoutSettings.value = next
        val _ = multiHudState.setGlobalLayout(
            globalScale = next.globalScale,
            paddingH = next.horizontalPadding,
            paddingTop = next.topPadding,
            paddingBottom = next.bottomPadding,
        )
    }

    fun setGlobalHudScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(globalScale = scale) }
    }

    fun setHudTopEssentialsScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(topEssentialsScale = scale) }
    }

    fun setHudMovementPadScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(movementPadScale = scale) }
    }

    fun setHudActionClusterScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(actionClusterScale = scale) }
    }

    fun setHudChatBarScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(chatBarScale = scale) }
    }

    fun setHudMinimapScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(minimapScale = scale) }
    }

    fun setHudPerfOverlayScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(perfOverlayScale = scale) }
    }

    fun setHudDesktopCameraHudScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(desktopCameraHudScale = scale) }
    }

    fun setHudMacroStripScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(macroStripScale = scale) }
    }

    fun setHudVoiceCaptionsScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(voiceCaptionsScale = scale) }
    }

    fun setHudHopItineraryScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(hopItineraryScale = scale) }
    }

    fun setHudSoundRadarScale(scale: Float) {
        updateHudOverlayLayoutSettings { it.copy(soundRadarScale = scale) }
    }

    fun setHudHorizontalPadding(padding: Float) {
        updateHudOverlayLayoutSettings { it.copy(horizontalPadding = padding) }
    }

    fun setHudTopPadding(padding: Float) {
        updateHudOverlayLayoutSettings { it.copy(topPadding = padding) }
    }

    fun setHudBottomPadding(padding: Float) {
        updateHudOverlayLayoutSettings { it.copy(bottomPadding = padding) }
    }

    fun applyHudPaddingPreset(preset: HudOverlayPaddingPreset) {
        updateHudOverlayLayoutSettings { it.withPreset(preset) }
    }

    fun setHudOneHandedMode(mode: OneHandedHudMode) {
        updateHudOverlayLayoutSettings { it.withOneHandedMode(mode) }
    }

    fun swapHudOneHandedSide() {
        updateHudOverlayLayoutSettings { it.withSwappedOneHandedHand() }
    }

    fun setHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        position: Hud2dClusterPosition,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) {
        updateHudOverlayLayoutSettings { it.withClusterPosition(clusterId, position, orientation) }
    }

    fun clearHud2dClusterPosition(
        clusterId: Hud2dClusterId,
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) {
        updateHudOverlayLayoutSettings { it.withoutClusterPosition(clusterId, orientation) }
    }

    fun resetHud2dClusterPositions(
        orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
    ) {
        updateHudOverlayLayoutSettings { it.withClearedClusterPositions(orientation) }
    }

    fun requestHud2dEditLayoutMode() {
        val nextId = (pendingHud2dEditLayoutRequest.value ?: 0L) + 1L
        pendingHud2dEditLayoutRequest.value = nextId
    }

    fun consumeHud2dEditLayoutRequest(requestId: Long) {
        if (pendingHud2dEditLayoutRequest.value == requestId) {
            pendingHud2dEditLayoutRequest.value = null
        }
    }

    fun resetHudOverlayLayoutSettings() {
        updateHudOverlayLayoutSettings { HudOverlayLayoutSettings.DEFAULT }
    }

    fun updateNavigationLayoutSettings(
        transform: (NavigationLayoutSettings) -> NavigationLayoutSettings,
    ) {
        val next = transform(navigationLayoutSettings.value).normalized()
        if (next == navigationLayoutSettings.value) return
        prefs.navigationLayoutSettings = next
        navigationLayoutSettings.value = next
    }

    fun applyNavigationLayoutPreset(preset: NavigationLayoutPreset) {
        updateNavigationLayoutSettings { it.withPreset(preset) }
    }

    fun resetNavigationLayoutSettings() {
        updateNavigationLayoutSettings { NavigationLayoutSettings.DEFAULT }
    }

    fun setHudTopEssentialsBarVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showTopEssentialsBar == visible) return
        prefs.hudShowTopEssentialsBar = visible
        _hudClusterVisibility.update { it.copy(showTopEssentialsBar = visible) }
    }

    fun setHudMovementPadVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showMovementPad == visible) return
        prefs.hudShowMovementPad = visible
        _hudClusterVisibility.update { it.copy(showMovementPad = visible) }
    }

    fun setHudActionClusterVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showActionCluster == visible) return
        prefs.hudShowActionCluster = visible
        _hudClusterVisibility.update { it.copy(showActionCluster = visible) }
    }

    fun setHudBottomChatBarVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showBottomChatBar == visible) return
        prefs.hudShowBottomChatBar = visible
        _hudClusterVisibility.update { it.copy(showBottomChatBar = visible) }
    }

    fun setHudInlineCamGfxOverlayVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showInlineCamGfxOverlay == visible) return
        prefs.hudShowInlineCamGfxOverlay = visible
        _hudClusterVisibility.update { it.copy(showInlineCamGfxOverlay = visible) }
    }

    fun toggleHudInlineCamGfxOverlayVisible() {
        setHudInlineCamGfxOverlayVisible(!_hudClusterVisibility.value.showInlineCamGfxOverlay)
    }

    fun setPerformanceOverlaysVisible(enabled: Boolean) {
        if (enabled) {
            if (!_hudClusterVisibility.value.showPerformanceOverlays) {
                setShowRenderStats(true)
            }
        } else {
            if (performanceMonitorEnabled.value) setPerformanceMonitorEnabled(false)
            if (showRenderStats.value) setShowRenderStats(false)
            if (showLagMeter.value) setShowLagMeter(false)
        }
    }

    fun showAllHudClusters() {
        val next = _hudClusterVisibility.value.withAllPrimaryClustersShown()
        if (next == _hudClusterVisibility.value) return
        prefs.hudShowTopEssentialsBar = true
        prefs.hudShowMovementPad = true
        prefs.hudShowActionCluster = true
        prefs.hudShowBottomChatBar = true
        _hudClusterVisibility.value = next
    }

    fun setDesktopCameraHudVisible(visible: Boolean) {
        if (_desktopCameraHudVisible.value == visible && _hudClusterVisibility.value.showDesktopCameraHud == visible) return
        prefs.hudShowDesktopCameraHud = visible
        _desktopCameraHudVisible.value = visible
        _hudClusterVisibility.update { it.copy(showDesktopCameraHud = visible) }
    }

    fun toggleDesktopCameraHudVisible() {
        setDesktopCameraHudVisible(!_desktopCameraHudVisible.value)
    }

    fun setHudHopItineraryVisible(visible: Boolean) {
        if (_hudClusterVisibility.value.showHopItinerary == visible) return
        prefs.hudShowHopItinerary = visible
        _hudClusterVisibility.update { it.copy(showHopItinerary = visible) }
    }

    fun setSoundRadarVisible(visible: Boolean) {
        val currentMode = audioSettings.value.soundRadarMode
        val nextMode = if (visible) {
            if (currentMode == SoundRadarMode.OFF) {
                SoundRadarMode.ALWAYS_ON
            } else {
                currentMode
            }
        } else {
            SoundRadarMode.OFF
        }
        if (nextMode != currentMode) {
            setAudio { it.copy(soundRadarMode = nextMode) }
        } else if (_hudClusterVisibility.value.soundRadarMode != nextMode) {
            _hudClusterVisibility.update { it.copy(soundRadarMode = nextMode) }
        }
    }

    fun syncVoiceLiveCaptionsVisibility(enabled: Boolean) {
        if (_hudClusterVisibility.value.showVoiceCaptions != enabled) {
            _hudClusterVisibility.update { it.copy(showVoiceCaptions = enabled) }
        }
    }

    fun reloadHudClusterVisibilityFromPrefs() {
        val loaded = prefs.hudClusterVisibilitySettings
        _hudClusterVisibility.value = loaded
        _desktopCameraHudVisible.value = loaded.showDesktopCameraHud
        _hudMacroStripVisible.value = loaded.showMacroStrip
    }

    // ---- Presence (Online / Away / Busy & Auto-Response) ---------------------------------------

    fun setPresenceStatus(status: PresenceStatus) {
        dndPresenceSyncController.onManualPresenceSelected(status)
        session.setPresence(status)
    }

    fun setSyncAndroidDndToBusy(enabled: Boolean) {
        prefs.syncAndroidDndToBusy = enabled
        syncAndroidDndToBusy.value = enabled
        syncSystemAudioPolicyObservation(dndPresenceSyncEnabled = enabled)
    }

    fun reloadVipFriendIds() {
        val loaded = prefs.loadVipFriendIds(activeAccountKey())
        vipFriendIds.value = loaded
        session.setVipFriendIds(loaded)
        companionAlertFilterPolicy.invalidateVipFriends()
    }

    fun setVipFriend(friendId: UUID, isVip: Boolean) {
        val current = vipFriendIds.value
        val updated = if (isVip) current + friendId else current - friendId
        if (updated == current) return
        vipFriendIds.value = updated
        prefs.saveVipFriendIds(activeAccountKey(), updated)
        session.setVipFriendIds(updated)
        companionAlertFilterPolicy.invalidateVipFriends()
    }

    fun toggleVipFriend(friendId: UUID) {
        setVipFriend(friendId, friendId !in vipFriendIds.value)
    }

    fun recordUserActivity() {
        session.recordUserActivity()
    }

    /** Re-reads presence auto-reply defaults from [prefs] after an in-app or system locale change. */
    fun refreshPresenceConfigForLocale(refreshContext: Context = app) {
        session.updatePresenceConfig(
            session.presenceConfig.value.copy(
                awayMessage = prefs.awayMessage(refreshContext),
                busyMessage = prefs.busyMessage(refreshContext),
                autoResponseMessage = prefs.autoResponseMessage(refreshContext),
                autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessage(refreshContext),
                autoResponseMutedMessage = prefs.autoResponseMutedMessage(refreshContext),
            ),
        )
    }

    fun setAutoResponseEnabled(enabled: Boolean) {
        prefs.autoResponseEnabled = enabled
        session.updatePresenceConfig(
            session.presenceConfig.value.copy(
                autoResponseEnabled = prefs.autoResponseEnabled,
            ),
        )
    }

    fun updateFriendTeleportPolicy(
        autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTp,
        busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDecline,
    ) {
        prefs.autoAcceptFriendTp = autoAcceptFriendTp
        prefs.busyExemptFriendsFromTpDecline = busyExemptFriendsFromTpDecline
        session.updatePresenceConfig(
            session.presenceConfig.value.copy(
                autoAcceptFriendTp = prefs.autoAcceptFriendTp,
                busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDecline,
            ),
        )
    }

    fun updatePresenceSettings(
        awayMessage: String,
        busyMessage: String,
        busyAutoDeclineTp: Boolean,
        busyAutoDeclineInventory: Boolean = prefs.busyAutoDeclineInventory,
        autoAwayTimeoutSeconds: Int = prefs.autoAwayTimeoutSeconds,
        autoAwayOnBackground: Boolean = prefs.autoAwayOnBackground,
        autoResponseEnabled: Boolean = prefs.autoResponseEnabled,
        autoResponseMessage: String = prefs.autoResponseMessage,
        autoResponseNonFriendsEnabled: Boolean = prefs.autoResponseNonFriendsEnabled,
        autoResponseNonFriendsMessage: String = prefs.autoResponseNonFriendsMessage,
        autoResponseMutedEnabled: Boolean = prefs.autoResponseMutedEnabled,
        autoResponseMutedMessage: String = prefs.autoResponseMutedMessage,
        autoAcceptFriendTp: Boolean = prefs.autoAcceptFriendTp,
        busyExemptFriendsFromTpDecline: Boolean = prefs.busyExemptFriendsFromTpDecline,
        syncAndroidDndToBusy: Boolean = prefs.syncAndroidDndToBusy,
        vipFriendsSkipAutoReply: Boolean = prefs.vipFriendsSkipAutoReply,
    ) {
        prefs.awayMessage = awayMessage
        prefs.busyMessage = busyMessage
        prefs.busyAutoDeclineTp = busyAutoDeclineTp
        prefs.autoAcceptFriendTp = autoAcceptFriendTp
        prefs.busyExemptFriendsFromTpDecline = busyExemptFriendsFromTpDecline
        prefs.busyAutoDeclineInventory = busyAutoDeclineInventory
        prefs.autoAwayTimeoutSeconds = autoAwayTimeoutSeconds
        prefs.autoAwayOnBackground = autoAwayOnBackground
        prefs.autoResponseEnabled = autoResponseEnabled
        prefs.autoResponseMessage = autoResponseMessage
        prefs.autoResponseNonFriendsEnabled = autoResponseNonFriendsEnabled
        prefs.autoResponseNonFriendsMessage = autoResponseNonFriendsMessage
        prefs.autoResponseMutedEnabled = autoResponseMutedEnabled
        prefs.autoResponseMutedMessage = autoResponseMutedMessage
        prefs.vipFriendsSkipAutoReply = vipFriendsSkipAutoReply
        setSyncAndroidDndToBusy(syncAndroidDndToBusy)
        session.updatePresenceConfig(
            session.presenceConfig.value.copy(
                awayMessage = prefs.awayMessage,
                busyMessage = prefs.busyMessage,
                busyAutoDeclineTp = prefs.busyAutoDeclineTp,
                autoAcceptFriendTp = prefs.autoAcceptFriendTp,
                busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDecline,
                busyAutoDeclineInventory = prefs.busyAutoDeclineInventory,
                autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSeconds,
                autoAwayOnBackground = prefs.autoAwayOnBackground,
                autoResponseEnabled = prefs.autoResponseEnabled,
                autoResponseMessage = prefs.autoResponseMessage,
                autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabled,
                autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessage,
                autoResponseMutedEnabled = prefs.autoResponseMutedEnabled,
                autoResponseMutedMessage = prefs.autoResponseMutedMessage,
                vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReply,
            ),
        )
    }

    // ---- Per-Account Chat & IM Logs (Zero-Permission App-Private Storage) ----------------------

    private fun connectedSelfName(): String? = if (session.state.value == ConnectionState.CONNECTED) {
        session.selfName?.takeIf { it.isNotBlank() }
    } else {
        null
    }

    fun activeGridAndResident(): Pair<String, String> {
        val connectedOrConnecting = session.state.value != ConnectionState.DISCONNECTED
        val grid = if (connectedOrConnecting && activeSessionGridKey.isNotBlank()) {
            activeSessionGridKey.trim()
        } else {
            prefs.gridKey.ifBlank { Grid.AGNI.key }
        }
        val name = connectedSelfName()
            ?: (if (connectedOrConnecting) activeSessionResidentName.trim().takeIf { it.isNotEmpty() } else null)
            ?: prefs.rememberedName.ifBlank { "resident" }
        return grid to name
    }

    fun activeAccountKey(): String {
        val (grid, name) = activeGridAndResident()
        return prefs.canonicalAccountScope(grid, name)
    }

    /** Load and apply the persisted custom Favorites order for the active avatar and grid. */
    fun syncFavoriteLandmarkOrderFromPrefs() {
        val (grid, name) = activeGridAndResident()
        val persisted = prefs.loadFavoriteLandmarkOrder(grid, name)
        session.setFavoriteLandmarkOrder(persisted)
    }

    /** Load and apply the persisted user-protected inventory folders for the active account. */
    fun syncUserProtectedFoldersFromPrefs() {
        val accountScope = activeAccountKey()
        val persisted = prefs.loadProtectedFolderIds(accountScope)
        session.setUserProtectedFolderIds(persisted)
    }

    /**
     * Protect or unprotect a personal custom inventory folder for the active account,
     * persisting immediately and updating [ViewerSession.inventory] in real time.
     * Returns `true` when [folderId] is protected after the update.
     */
    fun setFolderProtected(folderId: UUID, protected: Boolean): Boolean {
        val inv = session.inventory.value
        if (protected && !inv.canToggleUserProtection(folderId)) {
            return inv.isUserProtectedFolder(folderId)
        }
        val accountScope = activeAccountKey()
        val updated = LinkedHashSet(prefs.loadProtectedFolderIds(accountScope))
        if (protected) {
            val _ = updated.add(folderId)
        } else {
            val _ = updated.remove(folderId)
        }
        val normalized = updated.filterTo(LinkedHashSet()) { id ->
            !inv.isSystemProtectedFolder(id)
        }
        prefs.saveProtectedFolderIds(accountScope, normalized)
        session.setUserProtectedFolderIds(normalized)
        return folderId in normalized
    }

    /** Persist and apply a custom ordered list of Favorite landmark item UUIDs. */
    fun saveFavoriteLandmarkOrder(orderedIds: List<UUID>) {
        val (grid, name) = activeGridAndResident()
        val normalized = orderedIds.distinct()
        prefs.saveFavoriteLandmarkOrder(grid, name, normalized)
        session.setFavoriteLandmarkOrder(normalized)
    }

    /**
     * Move a favorite landmark up (`delta < 0`) or down (`delta > 0`) in the active resident's
     * Favorites order, persisting immediately and updating [ViewerSession.favoriteLandmarks]
     * (and therefore `FavoritesBar`) in real time.
     */
    fun moveFavoriteLandmark(itemId: UUID, delta: Int): Boolean {
        val currentIds = session.favoriteLandmarks.value.map { it.id }
        val updated = PlacesFavoriteReorderLogic.reorderFavoriteIds(currentIds, itemId, delta)
        if (updated == currentIds) return false
        saveFavoriteLandmarkOrder(updated)
        return true
    }

    fun refreshOutfitLookbookState(syncAppSearch: Boolean = true) {
        val accountScope = activeAccountKey()
        pinnedOutfitIds.value = outfitLookbookStore.loadPinnedIds(accountScope)
        outfitTagsByFolder.value = outfitLookbookStore.loadOutfitTags(accountScope)
        outfitColorsByFolder.value = outfitLookbookStore.loadOutfitDominantColors(accountScope)
        outfitWearHistoryByFolder.value = outfitLookbookStore.loadOutfitWearHistory(accountScope)
        outfitThumbnailRevision.value += 1L
        if (syncAppSearch) {
            scheduleAppSearchOutfitsSync(accountScope)
        }
    }

    fun togglePinnedOutfit(folderId: UUID): Boolean {
        val accountScope = activeAccountKey()
        val updated = outfitLookbookStore.togglePinned(accountScope, folderId)
        pinnedOutfitIds.value = updated
        scheduleAppSearchOutfitsSync(accountScope)
        return folderId in updated
    }

    fun saveOutfitTags(
        folderId: UUID,
        tags: List<OutfitTag>,
        fallbackName: String? = null,
    ) {
        val accountScope = activeAccountKey()
        val saved = outfitLookbookStore.saveOutfitTags(
            accountScope = accountScope,
            folderId = folderId,
            tags = tags,
            fallbackName = fallbackName,
        )
        outfitTagsByFolder.value = if (saved.isEmpty()) {
            outfitTagsByFolder.value - folderId
        } else {
            outfitTagsByFolder.value + (folderId to saved)
        }
        scheduleAppSearchOutfitsSync(accountScope)
    }

    fun updateOutfitDominantColorsInMemory(
        folderId: UUID,
        colors: List<Int>,
    ) {
        val normalized = OutfitColorPalette.normalizeSwatches(colors)
        if (normalized.isEmpty()) return
        if (outfitColorsByFolder.value[folderId] == normalized) return
        outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to normalized)
    }

    fun recordOutfitWear(
        folderId: UUID,
        fallbackName: String? = null,
        wornAtMs: Long = System.currentTimeMillis(),
    ) {
        val accountScope = activeAccountKey()
        val resolvedName = fallbackName?.trim()?.takeIf { it.isNotEmpty() }
            ?: session.inventory.value.folders[folderId]?.name
        val updated = outfitLookbookStore.recordOutfitWear(
            accountScope = accountScope,
            folderId = folderId,
            fallbackName = resolvedName,
            wornAtMs = wornAtMs,
        )
        outfitWearHistoryByFolder.value = outfitWearHistoryByFolder.value + (folderId to updated)
    }

    fun saveOutfitThumbnail(
        folderId: UUID,
        bitmap: android.graphics.Bitmap,
        overriddenRemoteAssetId: UUID? = null,
    ): Boolean {
        val accountScope = activeAccountKey()
        val fallbackName = session.inventory.value.folders[folderId]?.name
        val ok = outfitLookbookStore.saveThumbnail(
            accountScope = accountScope,
            folderId = folderId,
            source = bitmap,
            overriddenRemoteAssetId = overriddenRemoteAssetId,
            fallbackName = fallbackName,
        )
        if (ok) {
            val colors = outfitLookbookStore.loadOutfitDominantColors(accountScope)[folderId]
            if (!colors.isNullOrEmpty()) {
                outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to colors)
            }
            outfitThumbnailRevision.value += 1L
        }
        return ok
    }

    fun saveSyncedOutfitThumbnail(
        folderId: UUID,
        assetId: UUID,
        bitmap: android.graphics.Bitmap,
    ): Boolean {
        val accountScope = activeAccountKey()
        val fallbackName = session.inventory.value.folders[folderId]?.name
        val ok = outfitLookbookStore.saveSyncedThumbnail(
            accountScope = accountScope,
            folderId = folderId,
            assetId = assetId,
            source = bitmap,
            fallbackName = fallbackName,
        )
        if (ok) {
            val colors = outfitLookbookStore.loadOutfitDominantColors(accountScope)[folderId]
            if (!colors.isNullOrEmpty()) {
                outfitColorsByFolder.value = outfitColorsByFolder.value + (folderId to colors)
            }
            outfitThumbnailRevision.value += 1L
        }
        return ok
    }

    fun deleteOutfitThumbnail(folderId: UUID): Boolean {
        val deleted = outfitLookbookStore.deleteThumbnail(activeAccountKey(), folderId)
        outfitThumbnailRevision.value += 1L
        return deleted
    }

    /**
     * Captures the local avatar's current shape parameters, Bakes on Mesh textures, and worn
     * non-HUD attachments from [session.scene] and persists them for [folderId] under the active
     * canonical account scope so the offline 3D dressing room can reconstruct this outfit later.
     */
    fun captureOutfitAppearanceSnapshot(
        folderId: UUID,
        accountScope: String? = null,
        canonicalGridKey: String? = null,
        expectedEpoch: OutfitLookbookStore.WriteEpoch? = null,
    ): Boolean {
        val selfId = session.selfId ?: return false
        val selfAvatar = session.scene.findByFullId(selfId) ?: return false
        val appearance = session.scene.avatarAppearance(selfId)
        val resolvedScope: String
        val resolvedGridKey: String
        val explicitScope = accountScope?.trim()?.takeIf { it.isNotEmpty() }
        val explicitGridKey = canonicalGridKey?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitScope != null && explicitGridKey != null) {
            resolvedScope = explicitScope
            resolvedGridKey = explicitGridKey
        } else {
            val activeScope = resolveActiveLookbookScopeOrNull() ?: return false
            resolvedScope = explicitScope ?: activeScope.first
            resolvedGridKey = explicitGridKey ?: activeScope.second
        }
        val snapshot = OutfitAppearanceSnapshot.captureFromScene(
            folderId = folderId,
            gridKey = resolvedGridKey,
            selfAvatar = selfAvatar,
            appearance = appearance,
            scene = session.scene,
            legacyMaterialLookup = legacyMaterials::peek,
        ) ?: return false
        val ok = outfitLookbookStore.saveAppearanceSnapshot(
            accountScope = resolvedScope,
            snapshot = snapshot,
            expectedEpoch = expectedEpoch,
        )
        if (ok) {
            outfitThumbnailRevision.value += 1L
        }
        return ok
    }

    fun deleteOutfitLookbookEntry(folderId: UUID) {
        val accountScope = activeAccountKey()
        pinnedOutfitIds.value = outfitLookbookStore.deleteOutfit(accountScope, folderId)
        outfitTagsByFolder.value = outfitTagsByFolder.value - folderId
        outfitColorsByFolder.value = outfitColorsByFolder.value - folderId
        outfitWearHistoryByFolder.value = outfitWearHistoryByFolder.value - folderId
        outfitThumbnailRevision.value += 1L
        scheduleAppSearchOutfitsSync(accountScope)
    }

    private fun scheduleAppSearchFullAccountSync() = appSearchSyncController.scheduleFullAccountSync()

    fun scheduleAppSearchLandmarksSync(
        accountScope: String = activeAccountKey(),
        gridKey: String = activeGridAndResident().first,
        residentName: String = activeGridAndResident().second,
    ) = appSearchSyncController.scheduleLandmarksSync(accountScope, gridKey, residentName)

    fun scheduleAppSearchOutfitsSync(accountScope: String = activeAccountKey()) = appSearchSyncController.scheduleOutfitsSync(accountScope)

    private fun cancelAppSearchFriendsSync(resetCache: Boolean) = appSearchSyncController.cancelAll(resetCache)

    private suspend fun cancelAllPendingAppSearchSyncsAndJoin() = appSearchSyncController.cancelAllAndJoin()

    private suspend fun cancelPendingAppSearchSyncsForGrid(gridCacheKey: String) = appSearchSyncController.cancelForGrid(gridCacheKey)

    private suspend fun cancelPendingAppSearchSyncsForAccount(accountScope: String) = appSearchSyncController.cancelForAccount(accountScope)

    fun scheduleAppSearchFriendsSync(
        accountScope: String = activeAccountKey(),
        friends: List<app.linkpoint.core.model.Friend> = session.friends.value,
    ) = appSearchSyncController.scheduleFriendsSync(accountScope, friends)

    private fun scheduleAppSearchClearAccount(accountScope: String) = appSearchSyncController.scheduleClearAccount(accountScope)

    fun reloadContactSets() {
        contactSetState.value = prefs.loadContactSets(activeAccountKey())
    }

    fun setAvatarMarkColor(avatarId: UUID, color: MiniMapMarkColor) {
        avatarMarkColors.value = avatarMarkColors.value + (avatarId to color)
    }

    fun clearAvatarMarkColor(avatarId: UUID) {
        if (avatarId !in avatarMarkColors.value) return
        avatarMarkColors.value = avatarMarkColors.value - avatarId
    }

    fun clearAllAvatarMarkColors() {
        if (avatarMarkColors.value.isEmpty()) return
        avatarMarkColors.value = emptyMap()
    }

    fun reloadRecentPeople() {
        hydrateRecentPeopleForAccount(activeAccountKey())
    }

    private fun hydrateRecentPeopleForAccount(accountScope: String) {
        val loaded = prefs.loadRecentPeople(accountScope)
        synchronized(recentPeoplePersistenceLock) {
            recentPeopleBoundAccountScope = accountScope
            lastPersistedRecentAccountScope = accountScope
            lastPersistedRecentPeople = loaded
        }
        session.hydrateRecentPeople(loaded)
    }

    private fun persistRecentPeopleIfChanged(
        accountScope: String,
        entries: List<app.linkpoint.core.RecentPerson>,
    ) {
        if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) {
            return
        }
        val shouldPersist = synchronized(recentPeoplePersistenceLock) {
            if (recentPeopleBoundAccountScope != accountScope) {
                false
            } else if (lastPersistedRecentAccountScope == accountScope && lastPersistedRecentPeople == entries) {
                false
            } else {
                lastPersistedRecentAccountScope = accountScope
                lastPersistedRecentPeople = entries
                true
            }
        }
        if (shouldPersist) {
            prefs.saveRecentPeople(accountScope, entries)
        }
    }

    private fun clearInMemoryRecentPeopleForPurgedStorage() {
        synchronized(recentPeoplePersistenceLock) {
            val boundScope = recentPeopleBoundAccountScope
            if (boundScope != null) {
                lastPersistedRecentAccountScope = boundScope
                lastPersistedRecentPeople = emptyList()
            } else {
                lastPersistedRecentAccountScope = null
                lastPersistedRecentPeople = null
            }
        }
        session.clearRecentPeople()
    }

    /** Clears all recently encountered residents from both session state and per-account storage. */
    fun clearRecentPeople() {
        val accountScope = activeAccountKey()
        synchronized(recentPeoplePersistenceLock) {
            if (recentPeopleBoundAccountScope == accountScope) {
                lastPersistedRecentAccountScope = accountScope
                lastPersistedRecentPeople = emptyList()
            } else {
                lastPersistedRecentAccountScope = null
                lastPersistedRecentPeople = null
            }
        }
        session.clearRecentPeople()
        prefs.clearRecentPeople(accountScope)
    }

    /** Shared cross-surface resolver for Contact Set colors, badges, aliases, and presence alert rules. */
    fun resolveContactSet(
        residentId: UUID?,
        isBlocked: Boolean = false,
    ): ResolvedContactSetInfo = ContactSets.resolve(
        state = contactSetState.value,
        residentId = residentId,
        isBlocked = isBlocked,
    )

    internal fun updateContactSetsState(transform: (ContactSetState) -> ContactSetState) {
        val current = contactSetState.value
        val updated = transform(current)
        if (updated == current) return
        contactSetState.value = updated
        prefs.saveContactSets(activeAccountKey(), updated)
    }

    fun createContactSet(
        name: String,
        colorArgb: Long = ContactSets.DEFAULT_COLOR_ARGB,
        notifyPresence: Boolean = true,
        sortByOnline: Boolean = true,
        memberIds: Collection<UUID> = emptyList(),
    ) {
        updateContactSetsState { state ->
            ContactSets.createSet(
                state = state,
                name = name,
                colorArgb = colorArgb,
                notifyPresence = notifyPresence,
                sortByOnline = sortByOnline,
                memberIds = memberIds,
            )
        }
    }

    fun updateContactSet(
        setId: String,
        name: String,
        colorArgb: Long,
        notifyPresence: Boolean,
        sortByOnline: Boolean,
    ) {
        updateContactSetsState { state ->
            ContactSets.updateSet(
                state = state,
                setId = setId,
                name = name,
                colorArgb = colorArgb,
                notifyPresence = notifyPresence,
                sortByOnline = sortByOnline,
            )
        }
    }

    fun deleteContactSet(setId: String) {
        updateContactSetsState { state -> ContactSets.deleteSet(state, setId) }
    }

    fun setContactSetMembership(
        setId: String,
        residentId: UUID,
        isMember: Boolean,
    ) {
        updateContactSetsState { state ->
            ContactSets.setMembership(state, setId, residentId, isMember)
        }
    }

    fun setContactSetMembers(
        setId: String,
        memberIds: Collection<UUID>,
    ) {
        updateContactSetsState { state ->
            ContactSets.setMembers(state, setId, memberIds)
        }
    }

    fun setContactAlias(
        residentId: UUID,
        alias: String?,
    ) {
        updateContactSetsState { state ->
            ContactSets.setAlias(state, residentId, alias)
        }
    }

    fun currentHostSlurl(): String = teleportRallyController.currentHostSlurl()

    fun offerBatchTeleport(
        recipientIds: Collection<UUID>,
        message: String = "Join me",
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) = teleportRallyController.offerBatchTeleport(recipientIds, message, onComplete)

    fun startTeleportRally(
        title: String,
        onlineTargets: List<Pair<UUID, String>>,
        offlineTargets: List<Pair<UUID, String>> = emptyList(),
        message: String = "Join me",
        sendOfflineSlurl: Boolean = false,
        onComplete: ((sentCount: Int) -> Unit)? = null,
    ) = teleportRallyController.startTeleportRally(
        title = title,
        onlineTargets = onlineTargets,
        offlineTargets = offlineTargets,
        message = message,
        sendOfflineSlurl = sendOfflineSlurl,
        onComplete = onComplete,
    )

    fun resendTeleportRallyToPending(onComplete: ((sentCount: Int) -> Unit)? = null) = teleportRallyController.resendTeleportRallyToPending(onComplete)

    fun dismissTeleportRally() = teleportRallyController.dismissTeleportRally()

    /**
     * Captures a downscaled (`<= 256x320`) candidate outfit thumbnail bitmap from the live 3D
     * viewport hook if active, falling back to [lastCapturedSnapshot].
     */
    suspend fun captureOutfitCandidateBitmap(): android.graphics.Bitmap? {
        val liveSnap = try {
            activeWorldCaptureHook?.invoke(false, true, false)?.snapshot
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val _ = runCatching {
                android.util.Log.w(
                    "ViewerHost",
                    "Failed to capture live outfit candidate snapshot; falling back to cached snapshot: ${t.message ?: t::class.java.simpleName}",
                    t,
                )
            }
            null
        }
        if (liveSnap != null) {
            lastCapturedSnapshot.value = liveSnap
        }
        val snapshot = liveSnap ?: lastCapturedSnapshot.value ?: return null
        return withContext(Dispatchers.Default) {
            val decoded = BoundedBitmapDecoder.decodeByteArray(
                bytes = snapshot.jpegBytes,
                maxWidthPx = OutfitLookbookStore.MAX_THUMB_WIDTH,
                maxHeightPx = OutfitLookbookStore.MAX_THUMB_HEIGHT,
                preserveMinimumResolution = true,
            ) ?: return@withContext null
            val scaled = OutfitLookbookStore.downscaleThumbnail(decoded)
            if (scaled !== decoded && !decoded.isRecycled) {
                decoded.recycle()
            }
            scaled
        }
    }

    fun legacyActiveAccountKey(): String {
        val (grid, name) = activeGridAndResident()
        return "${grid}_$name"
    }

    fun activeAccountLabel(): String = connectedSelfName() ?: prefs.rememberedName.ifBlank { "Resident" }

    fun setChatLogsEnabled(enabled: Boolean) {
        prefs.chatLogsEnabled = enabled
        chatLogsEnabled.value = enabled
    }

    private fun launchLocalChatHistoryHydration(
        accountKey: String,
        legacyAccount: String?,
        selfId: UUID,
        includeGroupChat: Boolean = true,
    ) {
        chatHydrationJob?.cancel()
        chatHydrationJob = scope.launch(Dispatchers.IO) {
            chatLogStore.migrateLegacyAccountIfNeeded(accountKey, legacyAccount)
            val recent = chatLogStore.loadRecentByChannel(accountKey)
            if (session.state.value != ConnectionState.CONNECTED ||
                session.selfId != selfId ||
                activeAccountKey() != accountKey
            ) {
                return@launch
            }
            if (recent.isEmpty()) {
                if (includeGroupChat) {
                    groupChatHydratedForSession.set(true)
                }
                return@launch
            }
            // Pass liveEntries = emptyList() here so session.hydrateChatHistory performs the single
            // atomic one-for-one live deduplication pass inside _chat.update (avoiding double
            // consumption of repeated historical IMs within the 120s window).
            val hydrated = ChatHistoryHydrator.hydrate(
                recordsByChannel = recent,
                selfId = selfId,
                knownNames = session.knownNames.value,
                friends = session.friends.value,
                serverDmByPeer = emptyMap(),
                liveEntries = emptyList(),
            )
            if (coroutineContext[Job]?.isActive != true ||
                session.state.value != ConnectionState.CONNECTED ||
                session.selfId != selfId ||
                activeAccountKey() != accountKey
            ) {
                return@launch
            }
            if (hydrated.chatEntries.isNotEmpty()) {
                session.hydrateChatHistory(hydrated.chatEntries)
            }
            if (includeGroupChat && groupChatHydratedForSession.compareAndSet(false, true)) {
                if (hydrated.groupEntries.isNotEmpty()) {
                    session.hydrateGroupChatHistory(hydrated.groupEntries)
                }
            }
        }
    }

    fun setServerDmHistorySyncEnabled(enabled: Boolean) {
        prefs.serverDmHistorySyncEnabled = enabled
        serverDmHistorySyncEnabled.value = enabled
        session.setServerDmSyncEnabled(enabled)
        if (!enabled && chatLogsEnabled.value && session.state.value == ConnectionState.CONNECTED) {
            val selfId = session.selfId
            if (selfId != null) {
                launchLocalChatHistoryHydration(
                    accountKey = activeAccountKey(),
                    legacyAccount = legacyActiveAccountKey(),
                    selfId = selfId,
                    includeGroupChat = !groupChatHydratedForSession.get(),
                )
            }
        }
    }

    // ---- On-Device ML Kit Chat Translation -----------------------------------------------------

    fun setChatTranslationTargetLanguage(languageCode: String) {
        val normalized = SupportedTranslationLanguages.normalizeCode(languageCode) ?: "en"
        prefs.chatTranslationTargetLanguage = normalized
        chatTranslationFollowsAppLanguage.value = false
        chatTranslationTargetLanguage.value = normalized
    }

    fun setChatTranslationTargetLanguageFollowApp() {
        prefs.clearChatTranslationTargetLanguageOverride()
        chatTranslationFollowsAppLanguage.value = true
        chatTranslationTargetLanguage.value = prefs.resolveChatTranslationTargetLanguage(app)
    }

    fun setChatTranslationLocalAuto(enabled: Boolean) {
        prefs.chatTranslationLocalAuto = enabled
        chatTranslationLocalAuto.value = enabled
    }

    fun setChatTranslationThreadAuto(
        threadId: String,
        enabled: Boolean,
    ) {
        val updated = if (enabled) {
            chatTranslationAutoThreadIds.value + threadId
        } else {
            chatTranslationAutoThreadIds.value - threadId
        }
        prefs.chatTranslationAutoThreadIds = updated
        chatTranslationAutoThreadIds.value = updated
    }

    fun toggleChatTranslationThreadAuto(threadId: String) {
        setChatTranslationThreadAuto(threadId, threadId !in chatTranslationAutoThreadIds.value)
    }

    // ---- On-Device AI Catch-Up Digests & Smart Replies -----------------------------------------

    fun setChatAiDigestEnabled(enabled: Boolean) {
        prefs.chatAiDigestEnabled = enabled
        chatAiDigestEnabled.value = enabled
        if (!enabled) {
            chatIntelligenceController.resetSessionState()
        }
    }

    fun setChatAiSmartReplyEnabled(enabled: Boolean) {
        prefs.chatAiSmartReplyEnabled = enabled
        chatAiSmartReplyEnabled.value = enabled
    }

    fun setChatAiSmartReplyAutoSend(autoSend: Boolean) {
        prefs.chatAiSmartReplyAutoSend = autoSend
        chatAiSmartReplyAutoSend.value = autoSend
    }

    fun setChatAiDigestUnreadThreshold(threshold: Int) {
        val clamped = threshold.coerceIn(
            UnreadSliceCapture.MIN_UNREAD_THRESHOLD,
            UnreadSliceCapture.MAX_UNREAD_THRESHOLD,
        )
        prefs.chatAiDigestUnreadThreshold = clamped
        chatAiDigestUnreadThreshold.value = clamped
    }

    fun setChatAiWifiOnly(wifiOnly: Boolean) {
        prefs.chatAiWifiOnly = wifiOnly
        chatAiWifiOnly.value = wifiOnly
    }

    fun setChatAiThreadOptOut(threadKey: String, optedOut: Boolean) {
        val updated = if (optedOut) {
            chatAiOptOutThreadIds.value + threadKey
        } else {
            chatAiOptOutThreadIds.value - threadKey
        }
        prefs.chatAiOptOutThreadIds = updated
        chatAiOptOutThreadIds.value = updated
        if (optedOut) {
            chatIntelligenceController.cancelThreadJobs(threadKey, clearState = true)
        }
    }

    fun toggleChatAiThreadOptOut(threadKey: String) {
        setChatAiThreadOptOut(threadKey, threadKey !in chatAiOptOutThreadIds.value)
    }

    fun clearAllChatAiThreadOptOuts() {
        prefs.chatAiOptOutThreadIds = emptySet()
        chatAiOptOutThreadIds.value = emptySet()
    }

    /** Silence group chat alerts, notifications, and unread badges for [groupId] with [duration]. */
    fun silenceGroup(
        groupId: UUID,
        duration: GroupSilenceDuration,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(groupChatSilenceLock) {
            val pruned = _groupChatSilence.value.pruneExpired(nowMs)
            val next = when (duration) {
                GroupSilenceDuration.UNTIL_RELOG -> {
                    val nextPersisted = pruned.persisted - groupId
                    prefs.saveGroupChatMuteRules(nextPersisted, nowMs = nowMs)
                    GroupChatSilenceState(
                        persisted = nextPersisted,
                        untilRelog = pruned.untilRelog + groupId,
                    )
                }

                GroupSilenceDuration.INDEFINITE -> {
                    val nextPersisted = pruned.persisted + (groupId to PersistedGroupSilence.Indefinite)
                    prefs.saveGroupChatMuteRules(nextPersisted, nowMs = nowMs)
                    GroupChatSilenceState(
                        persisted = nextPersisted,
                        untilRelog = pruned.untilRelog - groupId,
                    )
                }

                GroupSilenceDuration.FIFTEEN_MINUTES,
                GroupSilenceDuration.ONE_HOUR,
                -> {
                    val durationMs = duration.durationMs ?: 0L
                    val nextPersisted = pruned.persisted + (groupId to PersistedGroupSilence.SnoozedUntil(nowMs + durationMs))
                    prefs.saveGroupChatMuteRules(nextPersisted, nowMs = nowMs)
                    GroupChatSilenceState(
                        persisted = nextPersisted,
                        untilRelog = pruned.untilRelog - groupId,
                    )
                }
            }
            _groupChatSilence.value = next
        }
        companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(activeGridCacheKey.value))
        backgroundNotifications.clearGroupChat(groupId)
        session.refreshChatUnreadState()
    }

    /** Immediately restore foreground sounds, background notifications, and unread badges for [groupId]. */
    fun unmuteGroup(
        groupId: UUID,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(groupChatSilenceLock) {
            val pruned = _groupChatSilence.value.pruneExpired(nowMs)
            val nextPersisted = pruned.persisted - groupId
            prefs.saveGroupChatMuteRules(nextPersisted, nowMs = nowMs)
            _groupChatSilence.value = GroupChatSilenceState(
                persisted = nextPersisted,
                untilRelog = pruned.untilRelog - groupId,
            )
        }
        companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(activeGridCacheKey.value))
        session.refreshChatUnreadState()
    }

    fun clearUntilRelogGroupSnoozes() {
        val cleared = synchronized(groupChatSilenceLock) {
            val current = _groupChatSilence.value
            if (current.untilRelog.isEmpty()) {
                false
            } else {
                _groupChatSilence.value = current.copy(untilRelog = emptySet())
                true
            }
        }
        if (cleared) {
            session.refreshChatUnreadState()
        }
    }

    fun reloadPersistedGroupChatSilence(
        gridScope: String,
        clearUntilRelog: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        synchronized(groupChatSilenceLock) {
            val reloaded = prefs.loadGroupChatMuteRules(gridScope = gridScope, nowMs = nowMs)
            val currentUntilRelog = if (clearUntilRelog) emptySet() else _groupChatSilence.value.untilRelog
            _groupChatSilence.value = GroupChatSilenceState(
                persisted = reloaded,
                untilRelog = currentUntilRelog,
            )
        }
        companionAlertFilterPolicy.invalidateGroupMuteRules(prefs.resolveGridScope(gridScope))
        session.refreshChatUnreadState()
    }

    fun setChatTranslationWifiOnly(wifiOnly: Boolean) {
        prefs.chatTranslationWifiOnly = wifiOnly
        chatTranslationWifiOnly.value = wifiOnly
    }

    fun defaultChatLogDisplayWindow(): Int = if (deviceTier == DeviceTier.CONSTRAINED) {
        ChatLogStore.CONSTRAINED_DISPLAY_WINDOW
    } else {
        ChatLogStore.DEFAULT_DISPLAY_WINDOW
    }

    suspend fun loadChatLogWindow(
        query: String = "",
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        limit: Int = defaultChatLogDisplayWindow(),
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): ChatLogWindow = withContext(Dispatchers.IO) {
        chatLogStore.loadWindow(
            accountKey = activeAccountKey(),
            query = query,
            channelKey = channelKey,
            limit = limit,
            legacyAccountKey = legacyActiveAccountKey(),
            icOnly = icOnly,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
        )
    }

    suspend fun exportChatLogsToStream(
        output: java.io.OutputStream,
        query: String = "",
        channelKey: String = ChatLogStore.CHANNEL_ALL,
        channelLabel: String = "All Channels",
        icOnly: Boolean = false,
        startTimestampMs: Long? = null,
        endTimestampMs: Long? = null,
    ): Int = withContext(Dispatchers.IO) {
        chatLogStore.exportPlainText(
            accountKey = activeAccountKey(),
            output = output,
            accountLabel = activeAccountLabel(),
            query = query,
            channelKey = channelKey,
            channelLabel = channelLabel,
            legacyAccountKey = legacyActiveAccountKey(),
            icOnly = icOnly,
            startTimestampMs = startTimestampMs,
            endTimestampMs = endTimestampMs,
        )
    }

    suspend fun clearChatLogs() = withContext(Dispatchers.IO) {
        chatHydrationJob?.cancel()
        chatHydrationJob = null
        groupChatHydratedForSession.set(false)
        chatLogStore.clear(activeAccountKey(), legacyActiveAccountKey())
        session.clearHistoricalChat()
    }

    fun updateLindenSpendGuardrails(config: LindenSpendGuardrailConfig) {
        lindenLedger.updateSpendGuardrails(activeAccountKey(), config)
    }

    suspend fun clearLindenLedger() {
        lindenLedger.clearHistory(activeAccountKey())
    }

    // ---- Built-In Client-Side Animation Overrider (AO) -----------------------------------------

    private fun resolveWorldAnimationSourceName(
        src: app.linkpoint.core.scene.SceneStore.WorldAnimationSource,
    ): String? {
        val obj = src.simObject
        if (obj != null) {
            session.objectPropertiesFor(obj.localId, obj.fullId ?: src.sourceId)
                ?.name
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
            var cur: app.linkpoint.core.scene.SimObject = obj
            var hops = 0
            while (cur.parentId != 0L && hops++ < 8) {
                val parent = session.scene.get(cur.parentId) ?: break
                if (parent.isAvatar) break
                cur = parent
            }
            if (cur.localId != obj.localId) {
                session.objectPropertiesFor(cur.localId, cur.fullId)
                    ?.name
                    ?.takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
        }
        return session.objectProperties.value[src.sourceId]?.name?.takeIf { it.isNotBlank() }
    }

    fun setMouselookActive(active: Boolean) {
        if (_aoMouselookActive.value != active) {
            _aoMouselookActive.value = active
        }
    }

    private fun currentAoLocomotion(): AoLocomotionState {
        val loco = session.locomotion.value
        val mouselook = loco.isMouselook || _aoMouselookActive.value
        return if (loco.isMouselook == mouselook) loco else loco.copy(isMouselook = mouselook)
    }

    private fun evaluateAoNow(forceNextStand: Boolean = false) {
        evaluateAoNowInternal(forceNextStand = forceNextStand, allowManualStopRestart = true)
    }

    private fun evaluateAoNowInternal(
        forceNextStand: Boolean = false,
        forceStepDirection: AoStepDirection? = null,
        selectSlot: AoSlot? = null,
        selectAssetId: UUID? = null,
        allowManualStopRestart: Boolean = true,
    ) {
        if (session.state.value != ConnectionState.CONNECTED) return
        val hudSources = session.scene.activeHudAnimationSources(session.selfId)
        val hudConflict = hudSources.isNotEmpty()
        val hudSourceName = hudSources.firstOrNull()?.let { hud ->
            hud.attachItemId
                ?.let { session.inventory.value.findItem(it)?.name }
                ?.takeIf { it.isNotBlank() }
                ?: "HUD AO"
        }
        val worldSources = session.scene.activeWorldAnimationSources(session.selfId)
        val worldSourceActive = worldSources.isNotEmpty()
        val worldSourceName = worldSources.firstOrNull()?.let { resolveWorldAnimationSourceName(it) }
        val simulatorActiveAnimations = session.selfActiveAnimations.value
        val updates = synchronized(aoLock) {
            if (session.state.value != ConnectionState.CONNECTED) return
            val (pendingUpdates, runtime) = aoController.evaluate(
                profile = aoProfile.value,
                locomotion = currentAoLocomotion(),
                nowMs = System.currentTimeMillis(),
                forceNextStand = forceNextStand,
                hudAoConflictDetected = hudConflict,
                hudAoConflictSourceName = hudSourceName,
                worldAnimationSourceActive = worldSourceActive,
                worldAnimationSourceName = worldSourceName,
                forceStepDirection = forceStepDirection,
                selectSlot = selectSlot,
                selectAssetId = selectAssetId,
                simulatorActiveAnimations = simulatorActiveAnimations,
                allowManualStopRestart = allowManualStopRestart,
            )
            aoRuntime.value = runtime
            pendingUpdates
        }
        if (updates.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
            session.sendAnimations(updates)
        }
    }

    private fun updateAoProfile(transform: (AoProfile) -> AoProfile) {
        val updated = transform(aoProfile.value)
        aoProfile.value = updated
        prefs.saveAoProfile(activeAccountKey(), updated, legacyActiveAccountKey())
        if (session.state.value == ConnectionState.CONNECTED) {
            evaluateAoNow()
        } else {
            synchronized(aoLock) {
                aoRuntime.value = AoRuntimeState(
                    enabled = updated.enabled,
                    activeSetId = updated.activeSet().id,
                    activeSetName = updated.activeSet().name,
                )
            }
        }
    }

    fun setAoEnabled(enabled: Boolean) {
        synchronized(poseStandLock) {
            val transition = poseStandController.onManualAoChanged(enabled)
            _poseStandState.value = transition.state
        }
        updateAoProfile { it.copy(enabled = enabled) }
    }

    // ---- Built-in Client-Side Pose Stand -------------------------------------------------------

    private fun activeSelfAvatarAnimations(): List<UUID> {
        val selfId = session.selfId ?: return emptyList()
        return session.scene.avatarAppearance(selfId)?.animations.orEmpty()
    }

    private fun applyPoseStandTransition(transition: PoseStandTransition) {
        _poseStandState.value = transition.state
        transition.aoEnabledChange?.let { targetAoEnabled ->
            updateAoProfile { it.copy(enabled = targetAoEnabled) }
        }
        if (transition.animationUpdates.isNotEmpty() && session.state.value == ConnectionState.CONNECTED) {
            session.sendAnimations(transition.animationUpdates)
        }
        val selfId = session.selfId
        if (selfId != null) {
            val previewId = transition.localPreviewAnimationId
            when {
                previewId != null -> {
                    session.scene.setLocalPreviewAnimation(selfId, previewId)
                }

                transition.clearLocalPreview -> {
                    session.scene.clearLocalPreviewAnimation(selfId)
                }
            }
        }
    }

    /** Enable or disable the built-in client-side Pose Stand (requires zero parcel rez permissions). */
    fun setPoseStandEnabled(enabled: Boolean) {
        val connected = session.state.value == ConnectionState.CONNECTED
        val transition = synchronized(poseStandLock) {
            if (enabled) {
                poseStandController.activate(
                    stance = poseStandController.state.selectedStance,
                    currentAoEnabled = aoProfile.value.enabled,
                    activeAvatarAnimations = activeSelfAvatarAnimations(),
                    connected = connected,
                )
            } else {
                poseStandController.deactivate(connected = connected)
            }
        }
        applyPoseStandTransition(transition)
    }

    /** Toggle the built-in client-side Pose Stand on or off. */
    fun togglePoseStand() {
        setPoseStandEnabled(!poseStandState.value.active)
    }

    /** Select a neutral Pose Stand stance, switching live if the Pose Stand is active. */
    fun selectPoseStandStance(stance: PoseStandStance) {
        prefs.poseStandSelectedStance = stance.id
        val connected = session.state.value == ConnectionState.CONNECTED
        val transition = synchronized(poseStandLock) {
            poseStandController.selectStance(stance = stance, connected = connected)
        }
        applyPoseStandTransition(transition)
    }

    /** Persist and update the Auto-Stand on Body Shape Studio open preference. */
    fun setPoseStandAutoStand(enabled: Boolean) {
        prefs.poseStandAutoStand = enabled
        val transition = synchronized(poseStandLock) {
            poseStandController.setAutoStand(enabled)
        }
        _poseStandState.value = transition.state
    }

    /** Activate Pose Stand automatically when Body Shape Studio opens if Auto-Stand is enabled. */
    fun onBodyShapeStudioOpened() {
        val connected = session.state.value == ConnectionState.CONNECTED
        val transition = synchronized(poseStandLock) {
            poseStandController.onBodyShapeStudioOpened(
                currentAoEnabled = aoProfile.value.enabled,
                activeAvatarAnimations = activeSelfAvatarAnimations(),
                connected = connected,
            )
        }
        applyPoseStandTransition(transition)
    }

    /** Release an Auto-Stand Pose Stand when Body Shape Studio closes. */
    fun onBodyShapeStudioClosed() {
        val connected = session.state.value == ConnectionState.CONNECTED
        val transition = synchronized(poseStandLock) {
            poseStandController.onBodyShapeStudioClosed(connected = connected)
        }
        applyPoseStandTransition(transition)
    }

    private fun handlePoseStandRegionChanged() {
        val connected = session.state.value == ConnectionState.CONNECTED
        val transition = synchronized(poseStandLock) {
            poseStandController.onRegionChanged(connected = connected)
        }
        applyPoseStandTransition(transition)
    }

    private fun handlePoseStandDisconnected() {
        val transition = synchronized(poseStandLock) {
            poseStandController.onDisconnected()
        }
        applyPoseStandTransition(transition)
    }

    // ---- Avatar Health Recovery ----------------------------------------------------------------

    /**
     * Stop all active animations on the self avatar via `AgentAnimation`, pausing client-side AO
     * first so it does not immediately restart animations during recovery.
     */
    fun stopAvatarAnimationsForRecovery(): app.linkpoint.core.AvatarHealthActionResult {
        if (aoProfile.value.enabled) {
            setAoEnabled(false)
        }
        return session.stopAvatarAnimations()
    }

    /**
     * Stop all active animations, pause client-side AO, revoke runtime permissions from animating
     * and session-granted script objects, and release script-captured controls.
     */
    fun stopAnimationsAndRevokeForRecovery(): app.linkpoint.core.AvatarHealthActionResult {
        if (aoProfile.value.enabled) {
            setAoEnabled(false)
        }
        return session.stopAnimationsAndRevokePermissions()
    }

    /** Resync worn mesh and scripted attachments with the region. */
    fun refreshAttachmentsForRecovery(): app.linkpoint.core.AvatarHealthActionResult = session.refreshWornAttachments()

    /** Force a full Bakes on Mesh and classic wearable appearance rebake. */
    fun forceAppearanceUpdateForRecovery(): app.linkpoint.core.AvatarHealthActionResult = session.forceAvatarAppearanceUpdate()

    /** Run full one-tap avatar recovery: pause AO, stop & revoke, reset skeleton, refresh attachments, and rebake. */
    fun fullAvatarResetForRecovery(onResetSkeleton: () -> Unit): app.linkpoint.core.AvatarHealthActionResult {
        if (aoProfile.value.enabled) {
            setAoEnabled(false)
        }
        return session.fullAvatarReset(onResetSkeleton = onResetSkeleton)
    }

    // ---- Animation Explorer --------------------------------------------------------------------

    private fun clearAoPlayingAssetIfMatched(animationId: UUID) {
        synchronized(aoLock) {
            if (aoController.clearPlayingAsset(animationId)) {
                aoRuntime.value = aoRuntime.value.copy(
                    playingAssetId = null,
                    playingName = null,
                )
            }
        }
    }

    /**
     * Stop a single animation on the self avatar without pausing the client-side AO so unrelated
     * Bento/AO animations and worn attachments keep running.
     */
    fun stopSingleAnimationForExplorer(animationId: UUID): app.linkpoint.core.AvatarHealthActionResult {
        val result = session.stopSingleAnimation(animationId)
        if (result.success) {
            clearAoPlayingAssetIfMatched(animationId)
        }
        return result
    }

    /**
     * Stop a single animation and revoke permissions only for its paired [sourceObjectId], without
     * pausing the client-side AO.
     */
    fun stopAndRevokeAnimationSourceForExplorer(
        animationId: UUID,
        sourceObjectId: UUID?,
    ): app.linkpoint.core.AvatarHealthActionResult {
        val result = session.stopAndRevokeAnimationSource(animationId, sourceObjectId)
        if (result.success) {
            clearAoPlayingAssetIfMatched(animationId)
        }
        return result
    }

    /**
     * Permanently blacklist an offending animation source object (or avatar) in [AssetBlacklistStore].
     */
    fun blacklistAnimationSource(
        sourceObjectId: UUID,
        sourceName: String,
        type: AssetBlacklistType = AssetBlacklistType.OBJECT,
    ): Boolean = derenderPermanent(sourceObjectId, sourceName, type)

    /**
     * Toggle a local-only animation preview on the self avatar using [SceneStore.setLocalPreviewAnimation].
     * Returns `true` if [animationId] is now actively previewing, or `false` if preview was cleared.
     */
    fun toggleLocalPreviewAnimation(animationId: UUID): Boolean {
        val selfId = session.selfId ?: return false
        if (selfId == Messages.NULL_UUID || animationId == Messages.NULL_UUID) {
            return false
        }
        val current = session.scene.localPreviewAnimation(selfId)
        return if (current == animationId) {
            session.scene.clearLocalPreviewAnimation(selfId)
            false
        } else {
            session.scene.setLocalPreviewAnimation(selfId, animationId)
            true
        }
    }

    /** Clear any active local-only animation preview overlay on the self avatar. */
    fun clearLocalPreviewAnimationForSelf() {
        val selfId = session.selfId ?: return
        if (selfId != Messages.NULL_UUID) {
            session.scene.clearLocalPreviewAnimation(selfId)
        }
    }

    fun selectAoSet(setId: String) = updateAoProfile { profile ->
        if (profile.sets.any { it.id == setId }) profile.copy(activeSetId = setId) else profile
    }

    fun createAoSet(name: String) {
        val clean = name.trim().ifBlank { "AO Set ${aoProfile.value.sets.size + 1}" }.take(40)
        val newSet = AoSet(name = clean)
        updateAoProfile { it.copy(activeSetId = newSet.id, sets = it.sets + newSet) }
    }

    fun renameAoSet(setId: String, newName: String) {
        val clean = newName.trim().take(40)
        if (clean.isEmpty()) return
        updateAoProfile { profile ->
            profile.copy(sets = profile.sets.map { if (it.id == setId) it.copy(name = clean) else it })
        }
    }

    fun deleteAoSet(setId: String) = updateAoProfile { profile ->
        if (profile.sets.size <= 1) return@updateAoProfile profile
        val remaining = profile.sets.filterNot { it.id == setId }
        val nextActive = if (profile.activeSetId == setId) remaining.first().id else profile.activeSetId
        profile.copy(activeSetId = nextActive, sets = remaining)
    }

    fun updateAoSetOptions(
        setId: String,
        standCycleSeconds: Int? = null,
        randomizeStands: Boolean? = null,
        sitOverrideMode: AoSitOverrideMode? = null,
        yieldToHudAo: Boolean? = null,
        mouselookStandDisable: Boolean? = null,
    ) = updateAoProfile { profile ->
        profile.copy(
            sets = profile.sets.map { set ->
                if (set.id != setId) {
                    set
                } else {
                    var updated = set.copy(
                        sitOverrideMode = sitOverrideMode ?: set.sitOverrideMode,
                        yieldToHudAo = yieldToHudAo ?: set.yieldToHudAo,
                        mouselookStandDisable = mouselookStandDisable ?: set.mouselookStandDisable,
                    )
                    if (standCycleSeconds != null || randomizeStands != null) {
                        val currentStand = updated.slotConfigFor(AoSlot.STAND)
                        updated = updated.withSlotConfig(
                            AoSlot.STAND,
                            currentStand.copy(
                                cycleSeconds = (standCycleSeconds ?: currentStand.cycleSeconds)
                                    .coerceIn(AoSlotConfig.MIN_CYCLE_SECONDS, AoSlotConfig.MAX_CYCLE_SECONDS),
                                randomize = randomizeStands ?: currentStand.randomize,
                            ),
                        )
                    }
                    updated
                }
            },
        )
    }

    fun updateAoSlotConfig(
        setId: String,
        slot: AoSlot,
        cycleEnabled: Boolean? = null,
        randomize: Boolean? = null,
        cycleSeconds: Int? = null,
    ) = updateAoProfile { profile ->
        profile.copy(
            sets = profile.sets.map { set ->
                if (set.id != setId) {
                    set
                } else {
                    val current = set.slotConfigFor(slot)
                    set.withSlotConfig(
                        slot,
                        current.copy(
                            cycleEnabled = cycleEnabled ?: current.cycleEnabled,
                            randomize = randomize ?: current.randomize,
                            cycleSeconds = (cycleSeconds ?: current.cycleSeconds)
                                .coerceIn(AoSlotConfig.MIN_CYCLE_SECONDS, AoSlotConfig.MAX_CYCLE_SECONDS),
                        ),
                    )
                }
            },
        )
    }

    fun addAnimationToAo(slot: AoSlot, item: InventoryItem) {
        val assetId = item.assetId ?: item.id
        val entry = AoAnimEntry(itemId = item.id, assetId = assetId, name = item.name.ifBlank { "Animation" })
        updateAoProfile { profile ->
            val activeId = profile.activeSet().id
            profile.copy(
                sets = profile.sets.map { set ->
                    if (set.id == activeId) set.withAnimationAdded(slot, entry) else set
                },
            )
        }
    }

    fun removeAnimationFromAo(slot: AoSlot, assetId: UUID) = updateAoProfile { profile ->
        val activeId = profile.activeSet().id
        profile.copy(
            sets = profile.sets.map { set ->
                if (set.id == activeId) set.withAnimationRemoved(slot, assetId) else set
            },
        )
    }

    fun moveAoAnimation(slot: AoSlot, fromIndex: Int, toIndex: Int) = updateAoProfile { profile ->
        val activeId = profile.activeSet().id
        profile.copy(
            sets = profile.sets.map { set ->
                if (set.id == activeId) set.withAnimationMoved(slot, fromIndex, toIndex) else set
            },
        )
    }

    fun stepAoSlotNow(direction: AoStepDirection) {
        if (session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled) {
            evaluateAoNowInternal(forceStepDirection = direction)
        }
    }

    fun selectAoSlotAnimation(slot: AoSlot, assetId: UUID) {
        val selected = synchronized(aoLock) {
            aoController.selectSlotIndex(aoProfile.value.activeSet(), slot, assetId, System.currentTimeMillis())
        }
        if (selected && session.state.value == ConnectionState.CONNECTED && aoProfile.value.enabled) {
            evaluateAoNowInternal(selectSlot = slot, selectAssetId = assetId)
        }
    }

    fun selectedAoIndexForSlot(slot: AoSlot): Int = synchronized(aoLock) {
        aoController.selectedIndexForSlot(slot)
    }

    // ---- Unified Beat Clock, Dance Deck & Synced Group Dance -----------------------------------

    fun setDanceDeckVisible(visible: Boolean) = danceDeckController.setDanceDeckVisible(visible)

    fun addDanceToDeck(item: InventoryItem) = danceDeckController.addDance(item)

    fun removeDanceFromDeck(assetId: UUID) = danceDeckController.removeDance(assetId)

    fun moveDanceInDeck(fromIndex: Int, toIndex: Int) = danceDeckController.moveDance(fromIndex, toIndex)

    fun setDanceBarInterval(interval: app.linkpoint.core.tools.DanceBarInterval) = danceDeckController.setBarInterval(interval)

    fun playDanceNow(assetId: UUID) = danceDeckController.playDanceNow(assetId)

    fun toggleDanceDeckPlayback() = danceDeckController.togglePlayback()

    fun tapDanceTempo() = danceDeckController.recordTapTempo()

    fun clearManualDanceTempo() = danceDeckController.clearManualTempo()

    fun startSyncedGroupDance() = danceDeckController.startSyncedGroupDance()

    fun inviteNearbyToSyncedDance(peerId: UUID, peerName: String) = danceDeckController.inviteNearbyToSyncedDance(peerId, peerName)

    fun acceptSyncedDanceInvite() = danceDeckController.acceptSyncedDanceInvite()

    fun declineSyncedDanceInvite() = danceDeckController.declineSyncedDanceInvite()

    fun leaveSyncedGroupDance() = danceDeckController.leaveSyncedGroupDance()

    // ---- DJ Booth & Club Host Performance Deck -------------------------------------------------

    fun performanceDeckNotificationState(): LiveSetNotificationState? = performanceDeckController.currentNotificationState()

    fun startPerformanceSet() = performanceDeckController.startSet()

    fun endPerformanceSet() = performanceDeckController.endSet()

    fun togglePerformanceSetActive() = performanceDeckController.toggleSetActive()

    fun resetPerformanceTipJar() = performanceDeckController.resetTipJar()

    fun clearPerformanceDeckFeedback() = performanceDeckController.clearFeedback()

    fun setPerformanceAutoAnnounce(enabled: Boolean) = performanceDeckController.setAutoAnnounceEnabled(enabled)

    fun setPerformanceAnnounceChannel(channel: Int) = performanceDeckController.setAnnounceChannel(channel)

    fun setPerformanceCooldownSeconds(seconds: Int) = performanceDeckController.setCooldownSeconds(seconds)

    fun setPerformanceTrackTemplate(template: String) = performanceDeckController.setTrackTemplate(template)

    fun setPerformanceThankYouTemplate(template: String) = performanceDeckController.setThankYouTemplate(template)

    fun setPerformanceNotificationSummary(enabled: Boolean) = performanceDeckController.setShowNotificationSummary(enabled)

    fun updatePerformanceCueMacro(cueId: String, label: String, message: String) = performanceDeckController.updateCueMacro(cueId, label, message)

    fun announceCurrentTrackNow(): Boolean = performanceDeckController.announceCurrentTrackNow()

    fun thankPerformanceSupporter(noticeId: Long): Boolean = performanceDeckController.thankSupporter(noticeId)

    fun triggerPerformanceCueMacro(cueId: String): Boolean = performanceDeckController.triggerCueMacro(cueId)

    fun selectPerformanceBookmark(bookmarkId: String?) = performanceDeckController.selectBookmark(bookmarkId)

    fun playPerformanceBookmarkLocally(bookmark: StreamBookmark): Boolean = performanceDeckController.playBookmarkLocally(bookmark)

    fun pushPerformanceBookmarkToParcel(bookmark: StreamBookmark): Boolean = performanceDeckController.pushBookmarkToParcel(bookmark)

    @androidx.annotation.VisibleForTesting
    fun recordPerformancePaymentNoticesForTesting(notices: List<PaymentNotice>) = performanceDeckController.onSessionPaymentNoticesChanged(activeAccountKey(), notices)

    /**
     * Fetches a ZHAO-II / Firestorm AO configuration notecard from inventory, loads its parent
     * folder if unloaded, resolves referenced animation names against sibling folder items first
     * and loaded inventory animations second, and creates a new [AoSet] (or populates
     * [targetSetId] when provided).
     */
    suspend fun importZhaoAoNotecard(
        notecard: InventoryItem,
        targetSetId: String? = null,
    ): ZhaoAoImportResult {
        val text = session.fetchNotecardText(notecard)
        val parsed = ZhaoAoNotecardParser.parse(text)
        val parentFolderId = notecard.parentId
        if (parentFolderId !in session.inventory.value.loaded) {
            try {
                session.fetchInventoryFolder(parentFolderId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort sibling folder fetch; fall back to currently loaded inventory.
            }
        }
        val inv = session.inventory.value
        val siblings = inv.items[parentFolderId].orEmpty()
        val allLoaded = inv.items.values.flatten()
        val existingTarget = targetSetId?.let { id -> aoProfile.value.sets.firstOrNull { it.id == id } }
        val resolvedSetName = existingTarget?.name
            ?: notecard.name.trim().ifBlank { "AO Set ${aoProfile.value.sets.size + 1}" }.take(40)
        val resolution = ZhaoAoNotecardParser.resolve(
            parsed = parsed,
            preferredAnimations = siblings,
            fallbackAnimations = allLoaded,
            setName = resolvedSetName,
        )
        if (resolution.importedCount == 0) {
            return resolution
        }
        var resultSetId: String? = null
        updateAoProfile { profile ->
            val target = targetSetId?.let { id -> profile.sets.firstOrNull { it.id == id } }
            if (target != null) {
                var merged: AoSet = target
                for ((slot, entries) in resolution.resolvedSlots) {
                    for (entry in entries) {
                        merged = merged.withAnimationAdded(slot, entry)
                    }
                }
                resultSetId = merged.id
                profile.copy(
                    activeSetId = merged.id,
                    sets = profile.sets.map { if (it.id == merged.id) merged else it },
                )
            } else {
                val newSet = AoSet(
                    name = resolvedSetName,
                    slots = resolution.resolvedSlots,
                )
                resultSetId = newSet.id
                profile.copy(
                    activeSetId = newSet.id,
                    sets = profile.sets + newSet,
                )
            }
        }
        return resolution.copy(setId = resultSetId, setName = resolvedSetName)
    }

    // ---- Multi-Account Alt Switcher ------------------------------------------------------------

    @Volatile
    var lastAccountCleanupJob: Job? = null

    /**
     * Save or update a resident account profile before connecting.
     *
     * Validates a non-blank [residentName], preserves any existing `lastLoginMs` timestamp when
     * updating an already saved profile (or uses `0L` for a brand-new profile), and persists only
     * non-secret profile metadata via [Prefs.upsertSavedAccount]. Passwords and MFA hashes stay
     * strictly inside Keystore-backed [SecretStore].
     */
    fun saveAccountProfile(
        grid: Grid,
        residentName: String,
        startLocation: String = "last",
    ): SavedAccountProfile? {
        val cleanName = residentName.trim()
        if (cleanName.isEmpty()) return null
        val normalizedStart = startLocation.trim().ifBlank { "last" }
        val targetIdentity = SavedAccountProfile(
            gridKey = grid.key,
            gridLabel = grid.label,
            residentName = cleanName,
        ).normalizedIdentity()
        val existingLastLoginMs = prefs.loadSavedAccounts()
            .firstOrNull { it.normalizedIdentity() == targetIdentity }
            ?.lastLoginMs ?: 0L
        val profile = SavedAccountProfile(
            gridKey = grid.key,
            gridLabel = grid.label,
            residentName = cleanName,
            startLocation = normalizedStart,
            lastLoginMs = existingLastLoginMs,
        )
        savedAccounts.value = prefs.upsertSavedAccount(profile)
        return profile
    }

    fun removeSavedAccount(profile: SavedAccountProfile, alsoClearPassword: Boolean = true) {
        val companionScope = profile.normalizedIdentity()
        if (companionSessionManager.isMonitoring(companionScope)) {
            val _ = scope.launch { companionSessionManager.disconnectCompanion(companionScope) }
        }
        if (alsoClearPassword) {
            prefs.clearSavedPassword(profile.gridKey, profile.residentName)
            savedPasswordCount.value = prefs.savedPasswordCount()
        }
        prefs.clearMfaHash(profile.gridKey, profile.residentName)
        val removedScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        val cleanGrid = profile.gridKey.trim()
        val cleanName = profile.residentName.trim()
        val legacyAccountKey = if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
            "${cleanGrid}_$cleanName"
        } else {
            null
        }
        cancelPendingLookbookWritesForAccount(removedScope)
        val _ = outfitLookbookStore.clearAccount(removedScope)
        val _ = snapshotJournalStore.clearAccount(removedScope)
        val _ = spatialPinStore.clearAccount(removedScope)
        val _ = scriptDialogShortcutsStore.clearAccount(removedScope)
        val _ = gestureSoundboardStore.clearAccount(removedScope)
        val _ = trackJournalStore.clearAccount(removedScope)
        parcelAudio.clearInMemoryTrackJournalIfAccountMatches(removedScope)
        val _ = offlineOutboxStore.clearAccount(removedScope)
        lindenLedger.clearAccount(removedScope)
        performanceDeckController.clearAccount(removedScope)
        landWatchdog.clearAccount(removedScope)
        notecardDraftStore.clearAccount(removedScope)
        hopItineraryController.clearAccount(removedScope)
        studioBuildSyncManifestStore.clearAccount(removedScope)
        cancelPendingInventorySnapshotWritesForAccount(removedScope)
        offlineInventorySnapshotStore.clearAccount(removedScope)
        cancelPendingGroupNoticeDigestWritesForAccount(removedScope)
        val _ = groupNoticeDigestCacheStore.clearAccount(removedScope)
        clearInMemoryGroupNoticeDigestIfAccountMatches(removedScope)
        scheduleAppSearchClearAccount(removedScope)
        prefs.clearRecentPeople(removedScope)
        savedAccounts.value = prefs.removeSavedAccount(profile.gridKey, profile.residentName)
        companionAlertFilterPolicy.invalidateVipFriends(profile.normalizedIdentity())
        cachedFavoritesRevision.value += 1L
        lastAccountCleanupJob = scope.launch(Dispatchers.IO) {
            chatLogStore.clear(removedScope, legacyAccountKey)
            val _ = runCatching { publishCacheOverview(caches.overview()) }
        }
        refreshOutfitLookbookState()
        if (removedScope == activeAccountKey()) {
            clearConnectedOutboxUiState()
            vipFriendIds.value = emptySet()
            session.setVipFriendIds(emptySet())
            session.setUserProtectedFolderIds(emptySet())
            contactSetState.value = ContactSetState.EMPTY
            avatarMarkColors.value = emptyMap()
            clearInMemoryRecentPeopleForPurgedStorage()
            aoProfile.value = AoProfile()
            synchronized(aoLock) {
                aoController.reset()
                aoRuntime.value = AoRuntimeState()
            }
            assetBlacklistStore.loadPermanent(
                entries = emptyList(),
                clearTemporary = false,
                selfAvatarId = session.selfId,
            )
            mediaDomainFilterStore.loadPermanent(
                rules = MediaFilterRules.EMPTY,
                clearSession = false,
            )
            roleplayController.resetSessionState()
        }
    }

    fun clearConnectedOutboxUiState() {
        outboxLoadJob?.cancel()
        outboxLoadJob = null
        outboxSyncJob?.cancel()
        outboxSyncJob = null
        pendingOutboxItems.value = emptyList()
        outboxReviewBannerVisible.value = false
        outboxReviewSheetOpen.value = false
        outboxSyncing.value = false
        outboxSyncNotice.value = null
    }

    fun loadPendingOutboxOnConnect(accountScope: String) {
        outboxLoadJob?.cancel()
        outboxLoadJob = scope.launch(Dispatchers.IO) {
            val loaded = when (val result = offlineOutboxStore.recoverInterruptedSyncingItems(accountScope)) {
                is OfflineOutboxLoadResult.Ok -> result.items
                OfflineOutboxLoadResult.EncryptionUnavailable -> emptyList()
            }
            if (session.state.value != ConnectionState.CONNECTED || activeAccountKey() != accountScope) {
                return@launch
            }
            pendingOutboxItems.value = loaded
            outboxReviewBannerVisible.value = loaded.isNotEmpty()
            if (loaded.isEmpty()) {
                outboxReviewSheetOpen.value = false
            }
        }
    }

    fun openOutboxReviewSheet() {
        outboxSyncNotice.value = null
        outboxReviewSheetOpen.value = true
    }

    fun dismissOutboxReviewBanner() {
        outboxReviewBannerVisible.value = false
    }

    fun dismissOutboxReviewSheet() {
        outboxReviewSheetOpen.value = false
    }

    fun discardPendingOutboxItem(itemId: String) {
        val accountScope = activeAccountKey()
        scope.launch(Dispatchers.IO) {
            val _ = offlineOutboxStore.removeItem(accountScope, itemId)
            val remaining = offlineOutboxStore.loadItems(accountScope)
            if (activeAccountKey() == accountScope) {
                pendingOutboxItems.value = remaining
                if (remaining.isEmpty()) {
                    outboxReviewBannerVisible.value = false
                    outboxReviewSheetOpen.value = false
                }
            }
        }
    }

    fun updatePendingOutboxImReply(itemId: String, newBody: String): OfflineOutboxResult<OfflineOutboxItem> {
        val accountScope = activeAccountKey()
        val result = offlineOutboxStore.updateImReply(accountScope, itemId, newBody)
        if (result is OfflineOutboxResult.Ok) {
            pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
        }
        return result
    }

    fun updatePendingOutboxNotecard(
        itemId: String,
        title: String,
        description: String,
        bodyText: String,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val accountScope = activeAccountKey()
        val result = offlineOutboxStore.updateNotecardDraft(accountScope, itemId, title, description, bodyText)
        if (result is OfflineOutboxResult.Ok) {
            pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
        }
        return result
    }

    fun updatePendingOutboxOutfitMode(itemId: String, replace: Boolean): OfflineOutboxResult<OfflineOutboxItem> {
        val accountScope = activeAccountKey()
        val result = offlineOutboxStore.updateOutfitEquipMode(accountScope, itemId, replace)
        if (result is OfflineOutboxResult.Ok) {
            pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
        }
        return result
    }

    fun queueOfflineStudioBuildSync(
        projectId: String,
        projectName: String,
        pfsFilePath: String,
        targetRegionName: String? = null,
        targetRegionHandle: Long? = null,
        targetParcelName: String? = null,
        uploadBundledAssets: Boolean = true,
        approvedUploadFeeLinden: Int? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val accountScope = activeAccountKey()
        val result = offlineOutboxStore.enqueueStudioBuildSync(
            accountScope = accountScope,
            projectId = projectId,
            projectName = projectName,
            pfsFilePath = pfsFilePath,
            targetRegionName = targetRegionName,
            targetRegionHandle = targetRegionHandle,
            targetParcelName = targetParcelName,
            uploadBundledAssets = uploadBundledAssets,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
            conflictResolution = conflictResolution,
        )
        if (result is OfflineOutboxResult.Ok) {
            pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
        }
        return result
    }

    fun updatePendingOutboxStudioBuild(
        itemId: String,
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String? = null,
        updateTargetRegion: Boolean = false,
    ): OfflineOutboxResult<OfflineOutboxItem> {
        val accountScope = activeAccountKey()
        val result = if (updateTargetRegion) {
            offlineOutboxStore.updateStudioBuildSync(
                accountScope = accountScope,
                itemId = itemId,
                uploadBundledAssets = uploadBundledAssets,
                approvedUploadFeeLinden = approvedUploadFeeLinden,
                conflictResolution = conflictResolution,
                targetRegionName = targetRegionName,
            )
        } else {
            offlineOutboxStore.updateStudioBuildSync(
                accountScope = accountScope,
                itemId = itemId,
                uploadBundledAssets = uploadBundledAssets,
                approvedUploadFeeLinden = approvedUploadFeeLinden,
                conflictResolution = conflictResolution,
            )
        }
        if (result is OfflineOutboxResult.Ok) {
            pendingOutboxItems.value = offlineOutboxStore.loadItems(accountScope)
        }
        return result
    }

    fun syncApprovedOutboxItems(
        approvedIds: Set<String>,
        onComplete: ((OfflineOutboxSyncReport) -> Unit)? = null,
    ) {
        if (outboxSyncing.value || approvedIds.isEmpty()) return
        val accountScope = activeAccountKey()
        val gateway = offlineOutboxGatewayOverride ?: createLiveOutboxSyncGateway()
        if (!gateway.isConnected()) return
        outboxSyncJob?.cancel()
        outboxSyncJob = scope.launch(Dispatchers.IO) {
            outboxSyncing.value = true
            outboxSyncNotice.value = null
            try {
                val coordinator = OfflineOutboxSyncCoordinator(
                    store = offlineOutboxStore,
                    gateway = gateway,
                )
                val report = coordinator.syncApproved(
                    accountScope = accountScope,
                    approvedIds = approvedIds,
                    onProgress = { remaining ->
                        if (activeAccountKey() == accountScope) {
                            pendingOutboxItems.value = remaining
                        }
                    },
                )
                val remaining = offlineOutboxStore.loadItems(accountScope)
                if (activeAccountKey() == accountScope) {
                    pendingOutboxItems.value = remaining
                    if (remaining.isEmpty()) {
                        outboxReviewBannerVisible.value = false
                        outboxReviewSheetOpen.value = false
                    }
                    outboxSyncNotice.value = when {
                        report.failedCount > 0 && report.succeededCount > 0 -> {
                            val syncedPart = app.resources.getQuantityString(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_SYNCED),
                                report.succeededCount,
                                report.succeededCount,
                            )
                            val failedPart = app.resources.getQuantityString(
                                ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_FAILED),
                                report.failedCount,
                                report.failedCount,
                            )
                            app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL), syncedPart, failedPart)
                        }

                        report.failedCount > 0 -> app.resources.getQuantityString(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_FAILED),
                            report.failedCount,
                            report.failedCount,
                        )

                        report.succeededCount > 0 -> app.resources.getQuantityString(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_SUCCEEDED),
                            report.succeededCount,
                            report.succeededCount,
                        )

                        else -> null
                    }
                }
                onComplete?.invoke(report)
            } finally {
                outboxSyncing.value = false
            }
        }
    }

    private fun createLiveOutboxSyncGateway(): OfflineOutboxSyncGateway = object : OfflineOutboxSyncGateway {
        override fun isConnected(): Boolean = session.state.value == ConnectionState.CONNECTED

        override fun currentAccountScope(): String = activeAccountKey()

        override suspend fun sendInstantMessage(peerId: UUID, messageBody: String, peerDisplayName: String) {
            session.sendInstantMessage(
                toId = peerId,
                text = messageBody,
                peerName = peerDisplayName,
            )
        }

        override suspend fun createNotecard(title: String, description: String, bodyText: String) {
            val inv = session.inventory.value
            val folderId = inv.personalSystemFolderId(7)
                ?: inv.rootId
                ?: throw OfflineOutboxSyncException(OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY)
            val _ = session.createNotecardAsync(
                folderId = folderId,
                name = title,
                bodyText = bodyText,
                description = description,
            )
        }

        override suspend fun wearOutfitFolder(folderId: UUID, replace: Boolean): OutfitActionResult = session.wearOutfitFolderResult(folderId = folderId, replace = replace)

        override suspend fun syncStudioBuild(
            payload: OfflineOutboxPayload.DeferredStudioBuildSync,
        ): StudioBuildSyncGatewayResult {
            if (!isConnected()) {
                return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.NOT_CONNECTED)
            }
            val pfsFile = File(payload.pfsFilePath)
            if (!pfsFile.isFile) {
                return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE)
            }
            val project = runCatching {
                pfsFile.inputStream().use { stream ->
                    StudioPlanCodec.readProject(stream, prefs.deviceTierDefaults.pfsReadLimits)
                }
            }.getOrElse {
                return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE)
            }
            val currentRegion = session.region.value
            val targetMismatch = validateStudioBuildSyncTarget(
                payload = payload,
                currentRegionHandle = currentRegion?.handle,
                currentRegionName = currentRegion?.name,
                currentParcelName = session.parcel.value?.name,
            )
            if (targetMismatch != null) {
                return StudioBuildSyncGatewayResult.Failed(targetMismatch)
            }
            val coordinator = StudioPlanRezCoordinator(
                session = ViewerSessionStudioPlanAdapter(session),
                manifestStore = studioBuildSyncManifestStore,
                accountScope = activeAccountKey(),
                assetBatchConcurrency = prefs.deviceTierDefaults.assetBatchConcurrency,
            )
            val preflight = coordinator.evaluatePreflight(project)
            if (!preflight.canRez) {
                return StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED)
            }
            val quoteSummary = if (payload.uploadBundledAssets) {
                val quote = coordinator.quoteAssetUploads(project)
                val approvedCap = payload.approvedUploadFeeLinden
                if (quote.totalUploadPrice > 0 && (approvedCap == null || quote.totalUploadPrice > approvedCap)) {
                    return StudioBuildSyncGatewayResult.Failed(
                        code = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
                        quotedUploadFeeLinden = quote.totalUploadPrice,
                    )
                }
                quote
            } else {
                null
            }
            return when (
                coordinator.rezOrReconcileProject(
                    project = project,
                    uploadBundledAssets = payload.uploadBundledAssets,
                    prequotedTextureUploads = quoteSummary?.quotesByLocalId.orEmpty(),
                    prequotedMaterialUploads = quoteSummary?.materialQuotesByLocalId.orEmpty(),
                    conflictResolution = payload.conflictResolution,
                )
            ) {
                is StudioPlanRezOutcome.Completed -> StudioBuildSyncGatewayResult.Completed

                is StudioPlanRezOutcome.Blocked ->
                    StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED)

                is StudioPlanRezOutcome.ConflictDetected ->
                    StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_CONFLICT_DETECTED)

                is StudioPlanRezOutcome.Interrupted,
                is StudioPlanRezOutcome.Cancelled,
                -> StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED)

                is StudioPlanRezOutcome.Failed ->
                    StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.SYNC_FAILED)
            }
        }
    }

    /** Opens the Alt Monitor bottom sheet and selects [accountScope] (or the first active companion). */
    fun openAltMonitorSheet(accountScope: String? = null) {
        val active = companionSessionManager.companionAlts.value
        val targetScope = accountScope?.takeIf { key -> active.any { it.accountScope == key } }
            ?: selectedCompanionAccountScope.value?.takeIf { key -> active.any { it.accountScope == key } }
            ?: active.firstOrNull()?.accountScope
        selectedCompanionAccountScope.value = targetScope
        if (targetScope != null) {
            companionSessionManager.markAltRead(targetScope)
            backgroundNotifications.clearCompanionNotifications(targetScope)
        }
        altMonitorSheetOpen.value = true
    }

    /** Closes the Alt Monitor bottom sheet. */
    fun closeAltMonitorSheet() {
        altMonitorSheetOpen.value = false
    }

    /** Selects a companion alt tab inside the Alt Monitor bottom sheet and clears its unread badge. */
    fun selectCompanionAlt(accountScope: String) {
        selectedCompanionAccountScope.value = accountScope
        companionSessionManager.markAltRead(accountScope)
        backgroundNotifications.clearCompanionNotifications(accountScope)
    }

    /**
     * Starts a headless companion alt session for [profile] without disconnecting the active 3D
     * primary [session]. Callers must run [BiometricGatePolicy] before invoking this method when
     * biometric saved-account unlock is enabled.
     */
    fun startCompanionAccount(profile: SavedAccountProfile): CompanionStartResult {
        val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
        val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
        val mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName)
        val result = companionSessionManager.startCompanion(
            profile = profile,
            grid = targetGrid,
            password = pwd,
            mfaHash = mfaHash,
            tosAccepted = prefs.tosAccepted(targetGrid.key),
        )
        when (result) {
            is CompanionStartResult.Started -> {
                selectedCompanionAccountScope.value = result.accountScope
                altMonitorSheetOpen.value = true
                connectivityObserver?.start()
                syncForegroundService()
            }

            is CompanionStartResult.AlreadyActive -> {
                selectedCompanionAccountScope.value = result.accountScope
                altMonitorSheetOpen.value = true
                connectivityObserver?.start()
                syncForegroundService()
            }

            is CompanionStartResult.LimitReached,
            CompanionStartResult.MissingSavedPassword,
            CompanionStartResult.TermsNotAccepted,
            CompanionStartResult.MatchesPrimaryAccount,
            -> Unit
        }
        return result
    }

    /**
     * Reconnects a disconnected headless companion alt session for [profile] in place while
     * preserving its inbox history. Callers must run [BiometricGatePolicy] before invoking this
     * method when biometric saved-account unlock is enabled.
     */
    fun reconnectCompanionAccount(profile: SavedAccountProfile): CompanionStartResult {
        val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
        val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
        val mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName)
        val result = companionSessionManager.reconnectCompanion(
            profile = profile,
            grid = targetGrid,
            password = pwd,
            mfaHash = mfaHash,
            tosAccepted = prefs.tosAccepted(targetGrid.key),
        )
        when (result) {
            is CompanionStartResult.Started -> {
                selectedCompanionAccountScope.value = result.accountScope
                connectivityObserver?.start()
                syncForegroundService()
            }

            is CompanionStartResult.AlreadyActive -> {
                selectedCompanionAccountScope.value = result.accountScope
                connectivityObserver?.start()
                syncForegroundService()
            }

            is CompanionStartResult.LimitReached,
            CompanionStartResult.MissingSavedPassword,
            CompanionStartResult.TermsNotAccepted,
            CompanionStartResult.MatchesPrimaryAccount,
            -> Unit
        }
        return result
    }

    /** Cleanly disconnects a headless companion alt without affecting the primary 3D session. */
    fun disconnectCompanionAccount(accountScope: String) {
        val _ = scope.launch {
            companionSessionManager.disconnectCompanion(accountScope)
            if (companionSessionManager.companionAlts.value.isEmpty()) {
                altMonitorSheetOpen.value = false
            }
        }
    }

    /**
     * Promotes a monitored companion alt to the active 3D primary session by cleanly disconnecting
     * its headless companion session first and then running [switchToSavedAccount].
     */
    fun promoteCompanionToPrimary(profile: SavedAccountProfile) {
        altMonitorSheetOpen.value = false
        val accountScope = profile.normalizedIdentity()
        val _ = scope.launch {
            companionSessionManager.disconnectCompanion(accountScope)
            switchToSavedAccount(profile)
        }
    }

    /** Selects an IM reply recipient for the specified companion alt. */
    fun selectCompanionReplyTarget(
        accountScope: String,
        peerId: UUID,
        peerName: String,
    ) {
        companionSessionManager.selectReplyTarget(accountScope, peerId, peerName)
    }

    /** Sends an inline IM over the companion alt's [ViewerSession] (never the primary session). */
    fun sendCompanionInstantMessage(
        accountScope: String,
        peerId: UUID,
        text: String,
        peerName: String? = null,
    ): Boolean = companionSessionManager.sendInstantMessage(
        accountScope = accountScope,
        peerId = peerId,
        text = text,
        peerName = peerName,
    )

    /** Accepts a pending inventory offer on the specified companion alt's [ViewerSession]. */
    fun acceptCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = companionSessionManager.acceptInventoryOffer(accountScope, offerId)

    /** Declines a pending inventory offer on the specified companion alt's [ViewerSession]. */
    fun declineCompanionInventoryOffer(
        accountScope: String,
        offerId: UUID,
    ): Boolean = companionSessionManager.declineInventoryOffer(accountScope, offerId)

    /**
     * Switch cleanly to a saved alt profile. If currently logged in, logs out first; if a saved
     * Keystore password exists and grid ToS is already accepted, signs right in automatically,
     * otherwise lands on LoginScreen pre-filled for that alt.
     */
    fun switchToSavedAccount(profile: SavedAccountProfile) {
        val previousScope = activeAccountKey()
        val targetScope = prefs.canonicalAccountScope(profile.gridKey, profile.residentName)
        if (previousScope != targetScope) {
            scheduleAppSearchClearAccount(previousScope)
        }
        userWantsConnected = false
        retainedGrid = null
        retainedSecret = ""
        retainedRemember = false
        autoReconnectController.cancel()
        loginJob?.cancel()
        loginJob = null
        loginUi.value = LoginUi.Idle
        val _ = worldTransitionEpoch.incrementAndGet()
        if (worldSession.value != null) {
            worldSession.value?.leave()
            worldSession.value = null
            activeWorldGrid = null
        }
        clearSessionTransientState(userInitiated = true)
        if (session.state.value == ConnectionState.DISCONNECTED) {
            retainedGrid = null
            prefs.rememberedName = profile.residentName
            prefs.startLocation = profile.startLocation
            prefs.remember = true
            prefs.gridKey = profile.gridKey
            val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
            val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
            if (pwd.isNotEmpty() && prefs.tosAccepted(targetGrid.key)) {
                val _ = syncActiveGridStateInMemory()
                login(
                    grid = targetGrid,
                    name = profile.residentName,
                    password = pwd,
                    remember = true,
                    start = profile.startLocation,
                    mfaToken = "",
                    savePassword = true,
                    tosAccepted = true,
                )
            } else {
                selectActiveGrid(profile.gridKey)
            }
            return
        }
        // Reflect the target grid immediately, even while the old session is
        // still logging out in the coroutine below; otherwise activeGrid
        // keeps resolving to the previous prefs.gridKey until activateGrid.
        prefs.gridKey = profile.gridKey
        val _ = syncActiveGridStateInMemory()
        scope.launch {
            session.logout()
            stopSessionForegroundService()
            repeat(40) {
                if (session.state.value == ConnectionState.DISCONNECTED) return@repeat
                delay(100L)
            }
            retainedGrid = null
            prefs.gridKey = profile.gridKey
            prefs.rememberedName = profile.residentName
            prefs.startLocation = profile.startLocation
            prefs.remember = true
            val pwd = prefs.savedPassword(profile.gridKey, profile.residentName)
            val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
            if (pwd.isNotEmpty() && prefs.tosAccepted(targetGrid.key)) {
                val _ = syncActiveGridStateInMemory()
                login(
                    grid = targetGrid,
                    name = profile.residentName,
                    password = pwd,
                    remember = true,
                    start = profile.startLocation,
                    mfaToken = "",
                    savePassword = true,
                    tosAccepted = true,
                )
            } else {
                activateGrid(profile.gridKey)
            }
        }
    }

    // ---- Shopping Tools: Guided Boxed-Object Quick Unpacker ----

    fun dismissUnpackProgress() {
        boxUnpackCoordinator.dismiss()
    }

    /** Manual safe recovery invoked when the resident taps Take Box on the unconfirmed banner. */
    fun takeUnpackedBox(localId: Long) {
        if (session.state.value == ConnectionState.CONNECTED) {
            val _ = runCatching { session.takeObject(localId) }
        }
        boxUnpackCoordinator.dismiss()
    }

    /** Manual cleanup invoked only when the resident explicitly confirms box deletion. */
    fun deleteUnpackedBox(localId: Long) {
        if (session.state.value == ConnectionState.CONNECTED) {
            val _ = runCatching { session.deleteObject(localId) }
        }
        boxUnpackCoordinator.dismiss()
    }

    /**
     * Unpacks a boxed Inventory object (`assetType == 6`) via [BoxUnpackCoordinator].
     * Never calls `deleteObject`.
     */
    fun unpackBoxItem(
        item: InventoryItem,
        alsoTryOn: Boolean = false,
    ) {
        boxUnpackCoordinator.unpackBoxItem(item, alsoTryOn = alsoTryOn)
    }

    /**
     * Non-destructive in-world unpack helper for already-rezzed boxes (`WorldActionSheet` and
     * `BuildStudioSheet`) via [BoxUnpackCoordinator].
     */
    fun unpackRezzedObject(
        obj: SimObject,
        displayName: String? = null,
        alsoWear: Boolean = false,
        tryOn: Boolean = false,
    ) {
        boxUnpackCoordinator.unpackRezzedObject(obj, displayName, alsoWear = alsoWear, tryOn = tryOn)
    }

    /**
     * Start or chain an in-memory Try-On Sandbox session for [folderId] without creating any
     * temporary inventory folders or links.
     */
    suspend fun tryOnOutfitFolderResult(
        folderId: UUID,
        demoName: String,
        replace: Boolean = false,
    ): OutfitActionResult = tryOnSandboxController.tryOnFolder(folderId, demoName) {
        session.wearOutfitFolderResult(folderId, replace = replace, includeGestures = false)
    }

    /** Refresh the active try-on diff against the latest appearance and ARC state. */
    fun refreshTryOnDiff() {
        tryOnSandboxController.refreshDiff()
    }

    /** Keep the currently worn demo items and clear the in-memory try-on baseline. */
    fun keepTryOnSession() {
        tryOnSandboxController.keep()
    }

    /** Keep the currently worn demo items and open the wardrobe filing handoff for tried folders. */
    fun keepAndFileTryOnSession() {
        tryOnSandboxController.keepAndFile()
    }

    /** Surface a reversible completion notice after filing or trashing try-on folders. */
    fun reportTryOnHandoffResult(
        demoName: String,
        folderIds: List<UUID>,
        summary: UiText,
        undoCommand: InventoryUndoCommand?,
        errorMessage: UiText? = null,
    ) {
        tryOnSandboxController.showHandoffResult(
            demoName = demoName,
            folderIds = folderIds,
            summary = summary,
            undoCommand = undoCommand,
            errorMessage = errorMessage,
        )
    }

    /** Keep the active try-on handoff open and surface an error notice. */
    fun reportTryOnHandoffError(errorMessage: UiText) {
        tryOnSandboxController.showHandoffError(errorMessage)
    }

    /** Dismiss any post-session filing or trash-demo handoff prompt. */
    fun dismissTryOnHandoff() {
        tryOnSandboxController.dismissHandoff()
    }

    /** Revert the avatar back to the original pre-try-on baseline snapshot (RLVa-gated per slot). */
    suspend fun revertTryOnSession(): app.linkpoint.core.TryOnRevertResult = tryOnSandboxController.revert()

    /** Toggle a single attachment diff entry (remove added or restore displaced item). */
    suspend fun toggleTryOnAttachmentDiff(
        entry: app.linkpoint.core.TryOnAttachmentDiffEntry,
    ): OutfitActionResult = tryOnSandboxController.toggleAttachmentDiff(entry)

    /** Toggle a single wearable/alpha diff entry (remove added or restore displaced item). */
    suspend fun toggleTryOnWearableDiff(
        entry: app.linkpoint.core.TryOnWearableDiffEntry,
    ): OutfitActionResult = tryOnSandboxController.toggleWearableDiff(entry)

    /** Dismiss any transient notice banner on the active try-on session. */
    fun dismissTryOnNotice() {
        tryOnSandboxController.clearNotice()
    }

    /** Copy a single item from an in-world object's task inventory into the resident's Inventory. */
    suspend fun copyTaskItemToInventory(
        obj: SimObject,
        item: TaskInventoryItem,
    ): TaskItemCopyResult {
        check(session.state.value == ConnectionState.CONNECTED) {
            "Not connected to simulator"
        }
        val destFolderId = session.defaultFolderForAssetType(item.assetType)
        return boxUnpackCoordinator.copySingleTaskItem(
            obj = obj,
            item = item,
            destFolderId = destFolderId,
        )
    }

    /**
     * Record an accepted inventory offer in the shopping-tools banner.
     * Delivery into inventory is not confirmed by the accept itself, so the
     * summary says exactly that instead of claiming the item arrived.
     */
    fun recordInventoryDelivery(
        itemName: String,
        source: String,
        itemCount: Int = 1,
        confirmed: Boolean = true,
    ) {
        val name = itemName.ifBlank { "Inventory item" }
        val from = source.ifBlank { "unknown sender" }
        boxUnpackCoordinator.recordDelivery(
            itemName = name,
            summary = if (confirmed) {
                UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_DELIVERED_FROM), itemCount, from, itemCount)
            } else {
                UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ACCEPTED_UNCONFIRMED_FROM), itemCount, from, itemCount)
            },
        )
        playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
        val status = if (confirmed) "confirmed" else "pending"
        bugReporter.recordBreadcrumb(
            "inventory",
            "Delivery ($status): $itemCount x $name from $from",
        )
    }
}

/**
 * Returns true when starting or updating [LocalGridService] via `startForegroundService` is safe:
 * below Android 12 (API 31) background foreground-service starts are allowed, and on Android 12+
 * either the app is in the foreground or [LocalGridService] is already running (safe to update in
 * place while the app is in the background).
 */
fun shouldStartLocalGridForegroundService(
    appInForeground: Boolean,
    serviceRunning: Boolean,
    sdkInt: Int = Build.VERSION.SDK_INT,
): Boolean = sdkInt < Build.VERSION_CODES.S || appInForeground || serviceRunning

/**
 * Polls live connectivity and wakes any scheduled auto-reconnect backoff when the app returns to
 * the foreground. [refreshConnectivity] runs before [wakeScheduledBackoff] so `NetworkMonitor`
 * reflects live capabilities before the wake signal fires.
 */
fun resumeConnectivityAndReconnectOnForegroundReturn(
    connectionState: ConnectionState,
    autoReconnectActive: Boolean,
    refreshConnectivity: () -> Unit,
    wakeScheduledBackoff: () -> Unit,
) {
    if (connectionState != ConnectionState.DISCONNECTED || autoReconnectActive) {
        refreshConnectivity()
    }
    if (autoReconnectActive) {
        wakeScheduledBackoff()
    }
}

/**
 * Formats the [ViewerService] foreground notification status text for active [AutoReconnectState]
 * phases, matching the `autoReconnectState` collector in [ViewerHost].
 */
fun formatAutoReconnectStatusText(state: AutoReconnectState): String? = when (state) {
    is AutoReconnectState.WaitingForNetwork -> "Waiting for network…"
    is AutoReconnectState.Scheduled -> "Reconnecting (${state.attempt}/${state.maxAttempts})…"
    is AutoReconnectState.Attempting -> "Reconnecting (${state.attempt}/${state.maxAttempts})…"
    AutoReconnectState.Idle, is AutoReconnectState.Exhausted -> null
}

/**
 * Returns `true` when [state] represents an active auto-reconnect lifecycle (`WaitingForNetwork`,
 * `Scheduled`, or `Attempting`), and `false` for terminal/inactive states (`Idle`, `Exhausted`).
 */
fun isAutoReconnectStateActive(state: AutoReconnectState): Boolean = state.isActive

/**
 * Resolves the effective [ConnectionState] for [ViewerService] notifications, Wi-Fi lock policy,
 * and reconciliation. While auto-reconnect is active (`autoReconnectActive == true`, defaulting to
 * `autoReconnectState.isActive`) and the live transport is `DISCONNECTED`, treats `DISCONNECTED`
 * as `RECONNECTING` so foreground service protection, Wi-Fi locks, and reconnecting titles remain
 * intact across waits, backoffs, and reconnect login attempts. Otherwise, while
 * `LoginClient.login()` is in flight (`loginInProgress == true`), treats `DISCONNECTED` as
 * `CONNECTING` so the foreground notification shows connecting status without publishing online
 * presence.
 */
fun resolveEffectiveKeepaliveConnectionState(
    primaryState: ConnectionState,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): ConnectionState = when {
    primaryState == ConnectionState.CONNECTED || companionState == ConnectionState.CONNECTED -> ConnectionState.CONNECTED
    primaryState == ConnectionState.RECONNECTING || companionState == ConnectionState.RECONNECTING -> ConnectionState.RECONNECTING
    primaryState == ConnectionState.CONNECTING || companionState == ConnectionState.CONNECTING -> ConnectionState.CONNECTING
    else -> primaryState
}

fun resolveKeepaliveAgentPaused(
    primaryState: ConnectionState,
    primaryAgentPaused: Boolean,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
    companionsAllPaused: Boolean = true,
): Boolean {
    val primaryConnected = primaryState == ConnectionState.CONNECTED
    val companionConnected = companionState == ConnectionState.CONNECTED
    return when {
        primaryConnected && companionConnected -> primaryAgentPaused && companionsAllPaused
        primaryConnected -> primaryAgentPaused
        companionConnected -> companionsAllPaused
        else -> primaryAgentPaused
    }
}

fun isPrimarySessionRecoveryEligible(primaryState: ConnectionState): Boolean = primaryState == ConnectionState.CONNECTED || primaryState == ConnectionState.RECONNECTING

fun resolveForegroundServiceConnectionState(
    connectionState: ConnectionState,
    loginInProgress: Boolean = false,
    autoReconnectState: AutoReconnectState = AutoReconnectState.Idle,
    autoReconnectActive: Boolean = autoReconnectState.isActive,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): ConnectionState {
    val primaryEffective = when {
        connectionState == ConnectionState.DISCONNECTED && autoReconnectActive -> ConnectionState.RECONNECTING
        connectionState == ConnectionState.DISCONNECTED && loginInProgress -> ConnectionState.CONNECTING
        else -> connectionState
    }
    return resolveEffectiveKeepaliveConnectionState(
        primaryState = primaryEffective,
        companionState = companionState,
    )
}

/**
 * Returns `true` when the resolved effective connection state should keep session power/Wi-Fi
 * locks active (`CONNECTED`, `CONNECTING`, or `RECONNECTING`).
 */
fun isEffectiveSessionActive(
    connectionState: ConnectionState,
    loginInProgress: Boolean = false,
    autoReconnectActive: Boolean = false,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
): Boolean {
    val effectiveState = resolveForegroundServiceConnectionState(
        connectionState = connectionState,
        loginInProgress = loginInProgress,
        autoReconnectActive = autoReconnectActive,
        companionState = companionState,
    )
    return effectiveState == ConnectionState.CONNECTED ||
        effectiveState == ConnectionState.CONNECTING ||
        effectiveState == ConnectionState.RECONNECTING
}

/**
 * Resolves the active [Grid] for [ViewerHost.activeGrid]. Returns [retainedGrid] only when a
 * Linden session is active or auto-reconnecting and the retained grid still exists in built-in
 * grids or [customGrids]; otherwise falls back to [Grid.byKey] for [selectedGridKey].
 */
fun resolveActiveGridState(
    retainedGrid: Grid?,
    lindenSessionActiveOrReconnecting: Boolean,
    selectedGridKey: String,
    customGrids: List<Grid>,
): Grid {
    if (retainedGrid != null && lindenSessionActiveOrReconnecting) {
        val retainedKey = retainedGrid.key.trim().lowercase(Locale.ROOT)
        val exists = Grid.ALL.any { it.key.trim().lowercase(Locale.ROOT) == retainedKey } ||
            customGrids.any { it.key.trim().lowercase(Locale.ROOT) == retainedKey }
        if (exists) return retainedGrid
    }
    return Grid.byKey(selectedGridKey, customGrids)
}

/**
 * Returns true when a cancelled or failed login attempt should stop [ViewerService]:
 * the session is still disconnected, auto-reconnect is not active, and no newer `loginJob`
 * has replaced the aborted login attempt.
 */
fun shouldStopForegroundServiceOnLoginAbort(
    connectionState: ConnectionState,
    autoReconnectActive: Boolean,
    replacedByNewerLogin: Boolean = false,
): Boolean = connectionState == ConnectionState.DISCONNECTED && !autoReconnectActive && !replacedByNewerLogin

/**
 * Reconciles [ViewerService] on foreground return when the session is [ConnectionState.CONNECTING],
 * [ConnectionState.RECONNECTING], or [ConnectionState.CONNECTED] (or when auto-reconnect or a
 * login request is active while [connectionState] is still [ConnectionState.DISCONNECTED]).
 * If [ViewerService] is not yet running, invokes [onStartService] before [onSync] so backgrounded
 * sessions recover foreground service protection immediately on foreground return.
 * Extracted as an internal top-level helper so pure-JVM tests can verify the exact gating.
 */
fun reconcileForegroundServiceOnForegroundReturn(
    connectionState: ConnectionState,
    serviceRunning: Boolean = ViewerService.isRunning && !ViewerService.stopPending,
    loginInProgress: Boolean = false,
    autoReconnectState: AutoReconnectState = AutoReconnectState.Idle,
    autoReconnectActive: Boolean = autoReconnectState.isActive,
    companionState: ConnectionState = ConnectionState.DISCONNECTED,
    onStartService: ((statusText: String) -> Unit)? = null,
    onSync: (statusText: String) -> Unit,
): Boolean {
    val effectiveState = resolveForegroundServiceConnectionState(
        connectionState = connectionState,
        loginInProgress = loginInProgress,
        autoReconnectState = autoReconnectState,
        autoReconnectActive = autoReconnectActive,
        companionState = companionState,
    )
    val statusText = when (effectiveState) {
        ConnectionState.CONNECTING -> "Connecting…"
        ConnectionState.RECONNECTING -> formatAutoReconnectStatusText(autoReconnectState) ?: "Reconnecting…"
        ConnectionState.CONNECTED -> "Connected"
        ConnectionState.DISCONNECTED, ConnectionState.LOGGING_OUT -> return false
    }
    if (!serviceRunning) {
        onStartService?.invoke(statusText)
    }
    onSync(statusText)
    return true
}

/**
 * Resolves whether [ViewerService] should retain `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`,
 * preserving foreground-service continuity across transient background pauses and stream reconnects
 * while [mediaContinuityActive] remains true.
 */
fun resolveForegroundServiceMediaActive(
    mediaActive: Boolean,
    mediaContinuityActive: Boolean,
): Boolean = mediaActive || mediaContinuityActive

/**
 * Transitions [drawerOpen] from `true` to `false` and invokes [onClosed] only on that transition,
 * ensuring repeated close calls when the drawer is already closed do not mark newly arrived alerts read.
 */
fun closeNotificationDrawerIfOpen(
    drawerOpen: MutableStateFlow<Boolean>,
    onClosed: () -> Unit,
): Boolean {
    if (!drawerOpen.compareAndSet(expect = true, update = false)) return false
    onClosed()
    return true
}

/**
 * Determines whether retained credentials are sufficient for background auto-reconnect,
 * including hosted on-device [Grid.LOCAL] sessions authenticated via an active local secret.
 */
fun canAutoReconnectCredentials(
    grid: Grid?,
    name: String,
    secret: String,
    hasLocalSecret: Boolean,
): Boolean {
    if (grid == null || name.isBlank()) return false
    return secret.isNotEmpty() || (grid.key == Grid.LOCAL.key && hasLocalSecret)
}

/**
 * Waits up to [timeoutMs] for an in-flight auto-reconnect login attempt to reach
 * [ConnectionState.CONNECTED], require MFA, fail cleanly, or time out.
 *
 * If the attempt times out (or user intent is revoked before connection completes), invokes
 * [onTimeoutCleanup] to cancel the stalled login job, abort the session connection, and reset
 * `loginUi` to [LoginUi.Idle] so the next retry starts cleanly from [ConnectionState.DISCONNECTED].
 */
fun resolveCriticalReadFlag(
    isAutoReconnect: Boolean,
    criticalMessageSeenGridKey: String?,
    gridKey: String,
): Boolean = !isAutoReconnect && criticalMessageSeenGridKey == gridKey

fun shouldRecordCriticalMessageSeen(
    isAutoReconnect: Boolean,
    failureCode: String?,
): Boolean = !isAutoReconnect && failureCode == "critical_message"

fun isKickDisconnect(
    hostLastDisconnectWasKick: Boolean,
    sessionLastDisconnectWasKick: Boolean,
): Boolean = hostLastDisconnectWasKick || sessionLastDisconnectWasKick

suspend fun cleanupCancelledReconnectAttempt(
    attemptLoginJob: Job?,
    currentLoginJob: () -> Job?,
    clearLoginJobIfSame: (Job?) -> Unit,
    connectionState: () -> ConnectionState,
    cancelSessionConnection: suspend () -> Unit,
    resetLoginUi: () -> Unit,
): Boolean {
    attemptLoginJob?.cancel()
    val activeLoginJob = currentLoginJob()
    val replacedByNewerLogin = activeLoginJob != null && activeLoginJob !== attemptLoginJob
    if (replacedByNewerLogin || connectionState() == ConnectionState.CONNECTED) {
        return false
    }
    clearLoginJobIfSame(attemptLoginJob)
    cancelSessionConnection()
    resetLoginUi()
    return true
}

fun executeCancelAutoReconnect(
    wasAutoReconnectActive: Boolean,
    autoReconnectState: AutoReconnectState,
    connectionState: ConnectionState,
    clearUserWantsConnected: () -> Unit,
    cancelController: () -> Unit,
    resetExhausted: () -> Unit,
    cancelReconnectLogin: () -> Unit,
    refreshActiveGrid: () -> Unit,
    drainOutboundChat: () -> List<String>,
    clearContinuityState: () -> Unit,
    cancelConnectionAndStopService: () -> Unit,
    stopServiceAndSyncGrid: () -> Unit,
    failTrackedDirectReplies: (List<String>) -> Unit,
): Boolean {
    val wasAutoReconnectExhausted = autoReconnectState is AutoReconnectState.Exhausted
    if ((wasAutoReconnectActive || wasAutoReconnectExhausted) && connectionState != ConnectionState.CONNECTED) {
        clearUserWantsConnected()
        cancelController()
        resetExhausted()
        if (wasAutoReconnectActive) {
            cancelReconnectLogin()
        }
        refreshActiveGrid()
        val drainedIds = drainOutboundChat()
        clearContinuityState()
        if (connectionState != ConnectionState.DISCONNECTED) {
            cancelConnectionAndStopService()
        } else {
            stopServiceAndSyncGrid()
        }
        failTrackedDirectReplies(drainedIds)
        return true
    }
    cancelController()
    resetExhausted()
    return false
}

fun upsertSavedLookPreset(
    existing: List<SavedLookPreset>,
    name: String,
    settings: CinematicLookSettings,
    idFactory: () -> String = { UUID.randomUUID().toString().take(8) },
): List<SavedLookPreset>? {
    val clean = name.trim().take(SavedLookPreset.MAX_NAME_LENGTH)
    if (clean.isEmpty()) return null
    val newPreset = SavedLookPreset(
        id = idFactory(),
        name = clean,
        settings = settings.sanitized(),
    ).sanitized()
    return (existing.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset)
        .takeLast(SavedLookPreset.MAX_SAVED_LOOK_PRESETS)
}

fun removeSavedLookPreset(
    existing: List<SavedLookPreset>,
    id: String,
): List<SavedLookPreset> = existing.filterNot { it.id == id }

/**
 * Returns whether a [ViewerNotice.Error] emitted by [ViewerSession] should be filed as a
 * non-fatal auto-bug report. Expected server-side rejections (such as an offline landmark
 * destination returning `TeleportFailed: no_host`) and transient handover circuit noise are
 * recorded as breadcrumbs instead of creating spurious GitHub auto-reports.
 */
fun shouldReportSessionErrorNotice(
    state: ConnectionState,
    notice: ViewerNotice.Error,
): Boolean = !shouldSuppressSessionErrorBugReport(notice, state) && !notice.expectedUserError

/**
 * Returns `true` when starting a login should immediately clear queued outbound chat and session
 * notifications because the target grid or resident differs from the previous session.
 * Same-grid, same-account auto-reconnect returns `false` so queued messages survive transient drops.
 */
fun shouldClearSessionStateOnLogin(
    isAutoReconnect: Boolean,
    previousGridKey: String?,
    targetGridKey: String?,
    previousResidentName: String?,
    targetResidentName: String?,
): Boolean {
    if (isAutoReconnect) return false
    val prevGrid = OutboundChatQueue.normalizeGridKey(previousGridKey)
    val nextGrid = OutboundChatQueue.normalizeGridKey(targetGridKey)
    if (prevGrid != null && nextGrid != null && prevGrid != nextGrid) {
        return true
    }
    val prevName = previousResidentName?.trim().orEmpty()
    val nextName = targetResidentName?.trim().orEmpty()
    return prevName.isNotEmpty() && nextName.isNotEmpty() && !prevName.equals(nextName, ignoreCase = true)
}

/**
 * Resolves a human-readable display label for a per-grid cache directory key by matching built-in
 * grid presets (`AGNI`, `ADITI`, `OSGRID`, `KITELY`, `LOCAL`, etc.) and saved [customGrids] via
 * [GridCacheKey.fromGrid], falling back to the raw [gridKey] for orphaned or unknown directories.
 */
fun resolveGridCacheDisplayLabel(
    gridKey: String,
    customGrids: Iterable<Grid>,
): String {
    val normalized = GridCacheKey.sanitize(gridKey)
    Grid.ALL.firstOrNull { GridCacheKey.fromGrid(it) == normalized }?.let { return it.label }
    customGrids.firstOrNull { GridCacheKey.fromGrid(it) == normalized }?.let { return it.label }
    return gridKey
}

const val METERED_TRAFFIC_FOREGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_FOREGROUND_POLL_INTERVAL_MS
const val METERED_TRAFFIC_BACKGROUND_POLL_INTERVAL_MS =
    CellularDataSaverPolicy.DEFAULT_BACKGROUND_POLL_INTERVAL_MS

internal data class MeteredTrafficPollState(
    val isMetered: Boolean,
    val isSessionActive: Boolean,
    val isForeground: Boolean,
    val pollIntervalMs: Long?,
)

/** Result of executing a saved [HudTapMacro] against the active worn HUDs and RLVa guards. */
data class HudTapMacroExecutionResult(
    val succeeded: Boolean,
    val message: String,
    val isRlvaBlocked: Boolean = false,
)

/**
 * Resolves the texture/sculpt fetch capability URL from [caps], preferring `GetTexture` and
 * falling back to `ViewerAsset` (matching `ViewerSession.kt` and SL Viewer `lltexturefetch.cpp`).
 */
fun resolveTextureCapability(caps: Map<String, String>): String? = app.linkpoint.core.net.Caps.resolveTextureCapability(caps)
