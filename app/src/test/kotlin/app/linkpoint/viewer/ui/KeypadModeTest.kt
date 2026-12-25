package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.KeyEvent
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.NavChrome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class KeypadModeTest {

    @Test
    fun detectKeypadHardwareReturnsTrueForNoTouchscreen() {
        val state = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_NOTOUCH,
            navigation = Configuration.NAVIGATION_NONAV,
            keyboard = Configuration.KEYBOARD_NOKEYS,
        )
        assertTrue(state.hasNoTouchscreen)
        assertFalse(state.hasDpadNavigation)
        assertFalse(state.has12KeyKeyboard)
        assertTrue(state.hardwareDetected)
        assertTrue(state.isKeypadActive)
    }

    @Test
    fun detectKeypadHardwareReturnsTrueForDpadNavigation() {
        val state = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_FINGER,
            navigation = Configuration.NAVIGATION_DPAD,
            keyboard = Configuration.KEYBOARD_NOKEYS,
        )
        assertFalse(state.hasNoTouchscreen)
        assertTrue(state.hasDpadNavigation)
        assertFalse(state.has12KeyKeyboard)
        assertTrue(state.hardwareDetected)
        assertTrue(state.isKeypadActive)
    }

    @Test
    fun detectKeypadHardwareReturnsTrueFor12KeyKeyboard() {
        val state = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_FINGER,
            navigation = Configuration.NAVIGATION_NONAV,
            keyboard = Configuration.KEYBOARD_12KEY,
        )
        assertFalse(state.hasNoTouchscreen)
        assertFalse(state.hasDpadNavigation)
        assertTrue(state.has12KeyKeyboard)
        assertTrue(state.hardwareDetected)
        assertTrue(state.isKeypadActive)
    }

    @Test
    fun detectKeypadHardwareReturnsFalseForTouchOnlyDevices() {
        val touchPhone = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_FINGER,
            navigation = Configuration.NAVIGATION_NONAV,
            keyboard = Configuration.KEYBOARD_NOKEYS,
        )
        assertFalse(touchPhone.hardwareDetected)
        assertFalse(touchPhone.isKeypadActive)

        val touchWithQwerty = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_FINGER,
            navigation = Configuration.NAVIGATION_NONAV,
            keyboard = Configuration.KEYBOARD_QWERTY,
        )
        assertFalse(touchWithQwerty.hardwareDetected)
        assertFalse(touchWithQwerty.isKeypadActive)

        val undefined = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_UNDEFINED,
            navigation = Configuration.NAVIGATION_UNDEFINED,
            keyboard = Configuration.KEYBOARD_UNDEFINED,
        )
        assertFalse(undefined.hardwareDetected)
        assertFalse(undefined.isKeypadActive)
    }

    @Test
    fun developerOverrideEnablesKeypadModeOnTouchHardware() {
        val state = detectKeypadHardware(
            touchscreen = Configuration.TOUCHSCREEN_FINGER,
            navigation = Configuration.NAVIGATION_NONAV,
            keyboard = Configuration.KEYBOARD_NOKEYS,
            developerOverrideEnabled = true,
        )
        assertFalse(state.hardwareDetected)
        assertTrue(state.developerOverrideEnabled)
        assertTrue(state.isKeypadActive)
    }

    @Test
    fun resolveEffectiveNavChromeForcesCompactDockForAll21LayoutPacksWhenKeypadActive() {
        assertEquals(21, NavChrome.entries.size)
        for (chrome in NavChrome.entries) {
            assertEquals(
                "Expected $chrome to resolve to COMPACT_DOCK when keypad mode is active",
                NavChrome.COMPACT_DOCK,
                resolveEffectiveNavChrome(requested = chrome, keypadActive = true),
            )
            assertEquals(
                "Expected $chrome to remain unchanged when keypad mode is inactive",
                chrome,
                resolveEffectiveNavChrome(requested = chrome, keypadActive = false),
            )
        }
    }

    @Test
    fun softKeyHostMaintainsLifoStackAndDispatchesSoftKeys() {
        val host = SoftKeyHost()
        var screenLeftCount = 0
        var screenRightCount = 0
        var dialogLeftCount = 0
        var dialogRightCount = 0

        host.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                left = SoftKeyAction("Options") { screenLeftCount++ },
                center = SoftKeyAction("Select") {},
                right = SoftKeyAction("Back") { screenRightCount++ },
            ),
        )
        assertEquals(1, host.depth)
        assertEquals("Options", host.activeEntry.value?.left?.label)

        // Push modal dialog on top
        host.pushOrUpdate(
            SoftKeyEntry(
                id = "dialog",
                left = SoftKeyAction("Confirm") { dialogLeftCount++ },
                right = SoftKeyAction("Cancel") { dialogRightCount++ },
            ),
        )
        assertEquals(2, host.depth)
        assertEquals("Confirm", host.activeEntry.value?.left?.label)
        assertEquals("Cancel", host.activeEntry.value?.right?.label)

        // Dispatch left soft key -> invokes dialog confirm
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_UP))
        assertEquals(1, dialogLeftCount)
        assertEquals(0, screenLeftCount)

        // Key repeat on ACTION_DOWN should be consumed without re-invoking
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN, repeatCount = 1))
        assertEquals(1, dialogLeftCount)

        // KEYCODE_MENU aliases to left soft key
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN))
        assertEquals(2, dialogLeftCount)

        // Dispatch right soft key -> invokes dialog cancel
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, dialogRightCount)

        // Pop dialog -> restores screen entry
        host.pop("dialog")
        assertEquals(1, host.depth)
        assertEquals("Options", host.activeEntry.value?.left?.label)
        assertEquals("Back", host.activeEntry.value?.right?.label)

        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, screenRightCount)

        host.pop("screen")
        assertEquals(0, host.depth)
        assertNull(host.activeEntry.value)
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
    }

    @Test
    fun softKeyHostRespectsDisabledActionsAndInterceptGuards() {
        var blocked = false
        var invoked = 0
        val host = SoftKeyHost(isInterceptBlocked = { blocked })
        host.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                left = SoftKeyAction("Options", enabled = true) { invoked++ },
                right = SoftKeyAction("Disabled", enabled = false) { invoked++ },
            ),
        )

        // Disabled right soft key does not consume or invoke
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(0, invoked)

        // Intercept blocked (e.g. text field or key-rebind capture) does not consume or invoke
        blocked = true
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertEquals(0, invoked)

        blocked = false
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertEquals(1, invoked)
    }

    @Test
    fun softKeyActionLegendOnlyRendersFullContrastWithoutConsumingKeyEvents() {
        var invoked = 0
        val host = SoftKeyHost()
        val legendAction = SoftKeyAction(label = "Select", legendOnly = true) { invoked++ }
        val disabledAction = SoftKeyAction(label = "Disabled", enabled = false) { invoked++ }
        val enabledAction = SoftKeyAction(label = "Options", enabled = true) { invoked++ }
        host.pushOrUpdate(
            SoftKeyEntry(
                id = "screen",
                left = legendAction,
                center = legendAction,
                right = disabledAction,
            ),
        )

        // Legend-only actions do not consume hardware soft-key events or invoke callbacks
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_MENU, KeyEvent.ACTION_DOWN))
        assertEquals(0, invoked)

        val fg = androidx.compose.ui.graphics.Color.White
        val disabled = fg.copy(alpha = 0.5f)
        assertEquals(
            "Legend-only soft-key slot must use full foreground contrast (alpha = 1.0f)",
            fg,
            softKeySlotColor(legendAction, fg, disabled),
        )
        assertEquals(
            "Enabled soft-key slot must use full foreground contrast",
            fg,
            softKeySlotColor(enabledAction, fg, disabled),
        )
        assertEquals(
            "Disabled non-legend soft-key slot must use dimmed disabled color",
            disabled,
            softKeySlotColor(disabledAction, fg, disabled),
        )
    }

    @Test
    fun shouldInterceptSoftKeyEventGuardsTextFieldsAndKeyRebindCapture() {
        assertTrue(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_LEFT,
                textInputFocused = false,
                rebindCaptureActive = false,
                isTextEditorFocused = false,
            ),
        )
        assertTrue(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                textInputFocused = false,
                rebindCaptureActive = false,
                isTextEditorFocused = false,
            ),
        )
        assertTrue(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_MENU,
                textInputFocused = false,
                rebindCaptureActive = false,
                isTextEditorFocused = false,
            ),
        )
        // Non-soft-key codes are never intercepted
        assertFalse(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_DPAD_CENTER,
                textInputFocused = false,
                rebindCaptureActive = false,
                isTextEditorFocused = false,
            ),
        )
        // Active text field, rebind capture, or Android text editor view block interception
        assertFalse(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_LEFT,
                textInputFocused = true,
                rebindCaptureActive = false,
                isTextEditorFocused = false,
            ),
        )
        assertFalse(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                textInputFocused = false,
                rebindCaptureActive = true,
                isTextEditorFocused = false,
            ),
        )
        assertFalse(
            shouldInterceptSoftKeyEvent(
                keyCode = KeyEvent.KEYCODE_MENU,
                textInputFocused = false,
                rebindCaptureActive = false,
                isTextEditorFocused = true,
            ),
        )
    }

    @Test
    fun androidManifestDeclaresOptionalTouchscreenFeature() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        )
        val manifestFile = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected AndroidManifest.xml to exist", manifestFile)

        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile!!)
        val features = doc.getElementsByTagName("uses-feature")
        var foundOptionalTouchscreen = false
        for (i in 0 until features.length) {
            val attrs = features.item(i).attributes
            val name = attrs.getNamedItemNS("http://schemas.android.com/apk/res/android", "name")?.nodeValue
            val required = attrs.getNamedItemNS("http://schemas.android.com/apk/res/android", "required")?.nodeValue
            if (name == "android.hardware.touchscreen" && required == "false") {
                foundOptionalTouchscreen = true
                break
            }
        }
        assertTrue(
            "AndroidManifest.xml must declare <uses-feature android:name=\"android.hardware.touchscreen\" android:required=\"false\" />",
            foundOptionalTouchscreen,
        )
    }

    @Test
    fun shouldEnableWorldAndPlanetSoftKeysRespectsActiveOverlayAndTextInputState() {
        assertTrue(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = false,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = true,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = true,
            ),
        )

        assertTrue(shouldEnablePlanetSoftKeys(isInPip = false, showLeaveConfirm = false, textInputFocused = false))
        assertFalse(shouldEnablePlanetSoftKeys(isInPip = true, showLeaveConfirm = false, textInputFocused = false))
        assertFalse(shouldEnablePlanetSoftKeys(isInPip = false, showLeaveConfirm = true, textInputFocused = false))
        assertFalse(shouldEnablePlanetSoftKeys(isInPip = false, showLeaveConfirm = false, textInputFocused = true))
    }

    @Test
    fun keypadMovementPadVisibilityAndClusterReservationRules() {
        // Touch-only phone/tablet keeps movement pad visible and reserves cluster space.
        assertTrue(shouldShowWorldMovementPadOverlay(showMovementPadSetting = true, keypadActive = false))
        assertTrue(shouldReserveMovementPadCluster(showMovementPadSetting = true, keypadActive = false))
        assertFalse(shouldShowWorldMovementPadOverlay(showMovementPadSetting = false, keypadActive = false))
        assertFalse(shouldReserveMovementPadCluster(showMovementPadSetting = false, keypadActive = false))

        // Flip phone / keypad mode hides movement pad and stops reserving cluster space.
        assertFalse(shouldShowWorldMovementPadOverlay(showMovementPadSetting = true, keypadActive = true))
        assertFalse(shouldReserveMovementPadCluster(showMovementPadSetting = true, keypadActive = true))

        // 2D HUD edit layout mode still permits editing the movement pad slot even in keypad mode.
        assertTrue(
            shouldShowWorldMovementPadOverlay(
                showMovementPadSetting = true,
                keypadActive = true,
                hud2dEditLayoutMode = true,
            ),
        )
        assertTrue(
            shouldReserveMovementPadCluster(
                showMovementPadSetting = true,
                keypadActive = true,
                hud2dEditLayoutMode = true,
            ),
        )
        assertFalse(
            shouldShowWorldMovementPadOverlay(
                showMovementPadSetting = false,
                keypadActive = true,
                hud2dEditLayoutMode = true,
            ),
        )
        assertTrue(
            shouldReserveMovementPadCluster(
                showMovementPadSetting = false,
                keypadActive = true,
                hud2dEditLayoutMode = true,
            ),
        )
    }

    @Test
    fun softKeyDispatchBeforeWorldInputPerformsSingleWorldHudToggleWithoutDoubleHandling() {
        val softKeyHost = SoftKeyHost()
        val worldInput = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }
        var hudFocused = false
        var globalMoreInvocations = 0
        var escapeRequestCount = 0

        softKeyHost.pushOrUpdate(
            SoftKeyEntry(
                id = "root",
                left = SoftKeyAction("Options") { globalMoreInvocations++ },
                right = SoftKeyAction("Back") {},
            ),
        )
        fun syncWorldEntry() {
            softKeyHost.pushOrUpdate(
                SoftKeyEntry(
                    id = "world",
                    left = SoftKeyAction(if (hudFocused) "Move" else "HUD") {
                        hudFocused = !hudFocused
                        worldInput.viewportFocused = !hudFocused
                        if (hudFocused) worldInput.clearHeld()
                    },
                    right = SoftKeyAction("Back") {},
                ),
            )
        }
        syncWorldEntry()

        val scope = CoroutineScope(Dispatchers.Unconfined)
        val escapeJob = scope.launch { worldInput.viewportFocusEscapeRequests.collect { escapeRequestCount++ } }
        try {
            // Simulate MainActivity dispatch order: soft-key gate + SoftKeyHost before worldInput.
            fun dispatchActivityKey(keyCode: Int, action: Int = KeyEvent.ACTION_DOWN): Boolean {
                val eligible = shouldInterceptSoftKeyEvent(
                    keyCode = keyCode,
                    textInputFocused = worldInput.textInputFocused,
                    rebindCaptureActive = worldInput.captureListener != null,
                    isTextEditorFocused = false,
                )
                if (eligible && softKeyHost.dispatchKeyEvent(keyCode = keyCode, action = action)) {
                    return true
                }
                return worldInput.dispatchKeyDirect(keyCode = keyCode, down = action == KeyEvent.ACTION_DOWN)
            }

            // Menu in Move mode -> switches to HUD mode once, without emitting a duplicate escape request or opening MORE.
            assertTrue(dispatchActivityKey(KeyEvent.KEYCODE_MENU))
            syncWorldEntry()
            assertTrue(hudFocused)
            assertFalse(worldInput.viewportFocused)
            assertEquals("Move", softKeyHost.activeEntry.value?.left?.label)
            assertEquals(0, globalMoreInvocations)
            assertEquals(0, escapeRequestCount)

            // Soft Left in HUD mode -> returns cleanly to Move mode without opening MORE.
            assertTrue(dispatchActivityKey(KeyEvent.KEYCODE_SOFT_LEFT))
            syncWorldEntry()
            assertFalse(hudFocused)
            assertTrue(worldInput.viewportFocused)
            assertEquals("HUD", softKeyHost.activeEntry.value?.left?.label)
            assertEquals(0, globalMoreInvocations)
            assertEquals(0, escapeRequestCount)
        } finally {
            escapeJob.cancel()
        }
    }

    @Test
    fun shouldEnableWorldSoftKeysSuppressesWorldEntryInZenMode() {
        assertTrue(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                zenMode = false,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                zenMode = true,
                theaterCockpitActive = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun softKeyHostBlocksDispatchWhileTextInputOrTextEditorFocused() {
        val host = SoftKeyHost()
        var rightInvoked = 0
        host.pushOrUpdate(
            SoftKeyEntry(
                id = "modal",
                right = SoftKeyAction("Close") { rightInvoked++ },
            ),
        )

        host.acquireTextInputFocus()
        assertTrue(host.isTextInputFocused)
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(0, rightInvoked)

        // Nested focus handoff keeps blocking until all holders release.
        host.acquireTextInputFocus()
        host.releaseTextInputFocus()
        assertTrue(host.isTextInputFocused)
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))

        host.releaseTextInputFocus()
        assertFalse(host.isTextInputFocused)

        // Focused-editor fallback blocks dispatch even without explicit text-input focus tracking.
        assertFalse(
            host.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                action = KeyEvent.ACTION_DOWN,
                isTextEditorFocused = true,
            ),
        )
        assertEquals(0, rightInvoked)

        // Once unfocused, dispatch succeeds normally.
        assertTrue(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(1, rightInvoked)
    }

    @Test
    fun softKeyHostIgnoreTextInputLockBypassesTextInputLocksWhileRespectingRebindCaptureAndEditorFocus() {
        var captureActive = false
        var externalTextFocused = false
        var rightInvoked = 0
        val host = SoftKeyHost(
            isInterceptBlocked = { captureActive },
            isExternalTextInputFocused = { externalTextFocused },
        )
        host.pushOrUpdate(
            SoftKeyEntry(
                id = "popup",
                right = SoftKeyAction("Close") { rightInvoked++ },
            ),
        )

        host.acquireTextInputFocus()
        externalTextFocused = true

        // Default dispatch remains blocked by both host and external text-input locks.
        assertFalse(host.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        assertEquals(0, rightInvoked)

        // Popup-scoped dispatch with ignoreTextInputLock = true bypasses parent text-input locks.
        assertTrue(
            host.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                action = KeyEvent.ACTION_DOWN,
                ignoreTextInputLock = true,
            ),
        )
        assertEquals(1, rightInvoked)

        // Active text editor inside the popup window still blocks soft-key dispatch.
        assertFalse(
            host.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                action = KeyEvent.ACTION_DOWN,
                isTextEditorFocused = true,
                ignoreTextInputLock = true,
            ),
        )
        assertEquals(1, rightInvoked)

        // Key-rebind capture remains an unconditional block even with ignoreTextInputLock = true.
        captureActive = true
        assertFalse(
            host.dispatchKeyEvent(
                keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                action = KeyEvent.ACTION_DOWN,
                ignoreTextInputLock = true,
            ),
        )
        assertEquals(1, rightInvoked)
    }

    @Test
    fun computeSoftKeySlotPlacementsReallocatesBlankSlotSpaceAndScalesProportionally() {
        // Blank left slot reserves 0 width so center and right can use the full 304px width.
        val blankLeft = computeSoftKeySlotPlacements(
            availableWidth = 304,
            gap = 8,
            leftIntrinsicWidth = 0,
            centerIntrinsicWidth = 110,
            rightIntrinsicWidth = 130,
            hasLeft = false,
            hasCenter = true,
            hasRight = true,
        )
        assertEquals(0, blankLeft.leftWidth)
        assertEquals(110, blankLeft.centerWidth)
        assertEquals(130, blankLeft.rightWidth)
        assertEquals(304 - 130, blankLeft.rightX)
        assertTrue(
            "Center slot must not overlap right slot (center end=${blankLeft.centerX + blankLeft.centerWidth}, rightX=${blankLeft.rightX})",
            blankLeft.centerX + blankLeft.centerWidth + 8 <= blankLeft.rightX,
        )

        // Overflowing intrinsic widths scale proportionally within usableWidth.
        val overflowing = computeSoftKeySlotPlacements(
            availableWidth = 300,
            gap = 8,
            leftIntrinsicWidth = 200,
            centerIntrinsicWidth = 100,
            rightIntrinsicWidth = 100,
            hasLeft = true,
            hasCenter = true,
            hasRight = true,
        )
        assertEquals(300 - 16, overflowing.leftWidth + overflowing.centerWidth + overflowing.rightWidth)
        assertTrue(overflowing.leftWidth > overflowing.centerWidth)
        assertTrue(overflowing.leftWidth + 8 <= overflowing.centerX)
        assertTrue(overflowing.centerX + overflowing.centerWidth + 8 <= overflowing.rightX)
    }
}
