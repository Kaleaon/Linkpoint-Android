package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.ViewerHost

fun executeDesktopMenuAction(
    action: DesktopMenuAction,
    host: ViewerHost,
    session: ViewerSession,
    onOpenAppearance: () -> Unit,
    onSelectDestination: (NavDestination) -> Unit,
    onToggleFloater: (String) -> Unit,
    onCycleWindowOrPane: (reverse: Boolean) -> Unit = {},
    isDesktopFloatersMode: Boolean = false,
    onOpenFloater: (String) -> Unit = { floaterId ->
        openDesktopFloaterInWorkspace(
            floaterId = floaterId,
            host = host,
            onPinWorldDestination = {},
        )
    },
    onOpenMoreModal: ((String?) -> Unit)? = null,
    onFocusMenuBar: () -> Unit = {},
) {
    val isConnected = session.state.value == ConnectionState.CONNECTED
    fun openMoreSubscreen(moreScreen: String) {
        if (isDesktopFloatersMode && onOpenMoreModal != null) {
            onOpenMoreModal(moreScreen)
        } else {
            val _ = host.requestAppNavigation(
                tab = "MORE",
                moreScreen = moreScreen,
                preserveReturnDestination = true,
            )
        }
    }
    when (action) {
        DesktopMenuAction.UploadAsset -> openMoreSubscreen("ASSET_UPLOAD")

        DesktopMenuAction.TakeSnapshot -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PHOTOTOOLS")
        }

        DesktopMenuAction.OpenPreferences -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("settings")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "SETTINGS",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.OpenCommandPalette -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "COMMAND_PALETTE")
        }

        DesktopMenuAction.OpenAbout -> openMoreSubscreen("HELP_GRID_STATUS")

        DesktopMenuAction.OpenAppearance -> onOpenAppearance()

        DesktopMenuAction.Logout -> host.logout()

        DesktopMenuAction.Undo -> host.requestDesktopBuildCommand(DesktopBuildCommand.UNDO)

        DesktopMenuAction.Redo -> host.requestDesktopBuildCommand(DesktopBuildCommand.REDO)

        DesktopMenuAction.ToggleBuildTools -> host.requestDesktopBuildCommand(DesktopBuildCommand.TOGGLE_BUILD_TOOLS)

        DesktopMenuAction.BuildModeFocus -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_FOCUS)

        DesktopMenuAction.BuildModeMove -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_MOVE)

        DesktopMenuAction.BuildModeRotate -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_ROTATE)

        DesktopMenuAction.BuildModeStretch -> host.requestDesktopBuildCommand(DesktopBuildCommand.MODE_STRETCH)

        DesktopMenuAction.OpenMyProfile -> {
            if (isDesktopFloatersMode) {
                host.dismissProfile()
                onOpenFloater("profile")
            } else {
                host.openOwnProfile()
            }
        }

        DesktopMenuAction.OpenOutfits -> onSelectDestination(NavDestination.OUTFITS)

        DesktopMenuAction.OpenAo -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AO")
        }

        DesktopMenuAction.OpenGestures -> openMoreSubscreen("GESTURES")

        is DesktopMenuAction.ToggleFloater -> onToggleFloater(action.floaterId)

        DesktopMenuAction.TeleportHome -> {
            if (isConnected) {
                session.teleportHome()
            }
        }

        DesktopMenuAction.ToggleWorldMap -> if (isDesktopFloatersMode) onToggleFloater("map") else onSelectDestination(NavDestination.MAP)

        DesktopMenuAction.ToggleMiniMap -> {
            val nextVisible = !host.miniMapState.value.visible
            host.setMiniMapVisible(nextVisible)
            if (nextVisible) {
                val _ = host.requestAppNavigation(tab = "WORLD")
            }
        }

        DesktopMenuAction.OpenPlaces -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("teleport")
            } else {
                val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "PLACES")
            }
        }

        DesktopMenuAction.ToggleFly -> {
            if (isConnected) {
                session.setFlying(!session.isFlying.value)
            }
        }

        DesktopMenuAction.ToggleSit -> {
            if (isConnected) {
                if (session.isSeated.value || session.isGroundSitting.value) {
                    val _ = session.standUp()
                } else {
                    val _ = session.sitOnGround()
                }
            }
        }

        DesktopMenuAction.OpenEnvironment -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "EEP_EDITOR")
        }

        DesktopMenuAction.OpenParcel -> onSelectDestination(NavDestination.PARCEL)

        DesktopMenuAction.OpenVoice -> {
            if (isDesktopFloatersMode) {
                onToggleFloater("voice")
            } else {
                host.openVoiceCallUi()
            }
        }

        DesktopMenuAction.ForceAppearanceRebake -> {
            if (isConnected) {
                val _ = runCatching { session.rebakeAvatarTextures() }
            }
        }

        DesktopMenuAction.ResetSkeleton -> {
            if (isConnected) {
                host.requestAvatarSkeletonReset()
            }
        }

        DesktopMenuAction.OpenScriptDebug -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "SCRIPT_DEBUG")
        }

        DesktopMenuAction.OpenAreaSearch -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("objects")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "AREA_SEARCH",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.ShowKeyboardShortcuts -> openMoreSubscreen("CONTROLS")

        DesktopMenuAction.OpenDiagnostics -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("diagnostics")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "DIAGNOSTICS",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.OpenAvatarHealth -> {
            val _ = host.requestAppNavigation(tab = "WORLD", worldTool = "AVATAR_HEALTH")
        }

        DesktopMenuAction.ToggleShowFriendsOnly -> host.toggleRenderFriendsOnly()

        DesktopMenuAction.OpenCache -> {
            if (isDesktopFloatersMode) {
                onOpenFloater("cache")
            } else {
                val _ = host.requestAppNavigation(
                    tab = "MORE",
                    moreScreen = "CACHE",
                    preserveReturnDestination = true,
                )
            }
        }

        DesktopMenuAction.CycleWindowOrPaneForward -> onCycleWindowOrPane(false)

        DesktopMenuAction.CycleWindowOrPaneBackward -> onCycleWindowOrPane(true)

        DesktopMenuAction.FocusMenuBar -> onFocusMenuBar()
    }
}
