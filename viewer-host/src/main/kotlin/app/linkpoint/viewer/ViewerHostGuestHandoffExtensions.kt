package app.linkpoint.viewer

import app.linkpoint.viewer.data.guestHandoffScreenPinningEnabled
import app.linkpoint.viewer.security.BiometricCapability
import app.linkpoint.viewer.security.GuestHandoffController
import app.linkpoint.viewer.security.GuestHandoffEntryResult
import app.linkpoint.viewer.security.GuestHandoffState
import kotlinx.coroutines.flow.StateFlow
import java.util.WeakHashMap

private val guestHandoffControllersLock = Any()
private val guestHandoffControllers = WeakHashMap<ViewerHost, GuestHandoffController>()

/** Per-host [GuestHandoffController] attached without growing `ViewerHost.kt`. */
val ViewerHost.guestHandoffController: GuestHandoffController
    get() = synchronized(guestHandoffControllersLock) {
        guestHandoffControllers.getOrPut(this) {
            GuestHandoffController(
                initialScreenPinningEnabled = prefs.guestHandoffScreenPinningEnabled,
                persistScreenPinningEnabled = { enabled ->
                    prefs.guestHandoffScreenPinningEnabled = enabled
                },
                onActiveChanged = { active ->
                    session.setGuestHandoffActive(active)
                    privacyShieldController.setGuestHandoffActive(active)
                    if (active) {
                        clearGuestHandoffSensitiveOverlays()
                    }
                },
            )
        }
    }

internal fun ViewerHost.guestHandoffControllerIfCreated(): GuestHandoffController? = synchronized(guestHandoffControllersLock) {
    guestHandoffControllers[this]
}

/** Reactive session-scoped state for Guest Handoff Mode. */
val ViewerHost.guestHandoffState: StateFlow<GuestHandoffState>
    get() = guestHandoffController.state

/** Fast non-allocating check used by fail-closed host guards. */
val ViewerHost.isGuestHandoffActive: Boolean
    get() = guestHandoffControllerIfCreated()?.isActive == true

/**
 * Attempts to enter Guest Handoff Mode for the active session.
 * Fails closed when [capability] is unavailable.
 */
fun ViewerHost.enterGuestHandoffMode(capability: BiometricCapability): GuestHandoffEntryResult = guestHandoffController.enter(capability)

/** Exits Guest Handoff Mode after verified biometric/device-credential authentication. */
fun ViewerHost.exitGuestHandoffModeVerified() {
    guestHandoffController.exitVerified()
}

/** Updates the optional Android screen-pinning (`startLockTask`) toggle while unlocked. */
fun ViewerHost.setGuestHandoffScreenPinningEnabled(enabled: Boolean) {
    guestHandoffController.setScreenPinningEnabled(enabled)
}

/** Records whether Android `startLockTask()` is currently active on the foreground activity. */
fun ViewerHost.onGuestHandoffLockTaskStateChanged(active: Boolean) {
    guestHandoffControllerIfCreated()?.setLockTaskActive(active)
}

/** Resets Guest Handoff Mode cleanly on full session logout. */
internal fun ViewerHost.resetGuestHandoffOnLogout() {
    guestHandoffControllerIfCreated()?.resetOnLogout()
    session.setGuestHandoffActive(false)
    privacyShieldController.setGuestHandoffActive(false)
}

private fun ViewerHost.clearGuestHandoffSensitiveOverlays() {
    paymentTarget.value = null
    profileTarget.value = null
    imTarget.value = null
    inventoryShareTarget.value = null
    pendingChatDropPayload.value = null
    pendingInventoryReveal.value = null
    pendingBuildStudioEdit.value = null
    pendingAttachmentFitter.value = null
    pendingDesktopBuildCommand.value = null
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
    pendingOpenEepEditor.value = false
    pendingOpenLinkManager.value = null
    notificationDrawerOpen.value = false
    placesDrawerOpen.value = false
    val _ = requestAppNavigation(
        tab = "WORLD",
        clearMoreScreen = true,
    )
}
