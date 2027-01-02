package app.linkpoint.viewer

import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AdaptiveSplitCockpitPane
import app.linkpoint.viewer.ui.FloaterWindowFrame
import app.linkpoint.viewer.ui.SplitCockpitPane
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.classifyLinkpointWindowClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class CompanionPaneActivityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun manifestRegistersCompanionPaneActivityAsUnexportedResizeableAlwaysDocument() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val info = app.packageManager.getActivityInfo(
            android.content.ComponentName(app, CompanionPaneActivity::class.java),
            0,
        )
        assertFalse("CompanionPaneActivity must not be exported", info.exported)
        assertEquals(
            "CompanionPaneActivity must declare documentLaunchMode=always",
            ActivityInfo.DOCUMENT_LAUNCH_ALWAYS,
            info.documentLaunchMode,
        )
    }

    @Test
    fun coldLaunchKeepsHostNullShowsFallbackAndOpensMainActivity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull(app.hostOrNull)

        val launchIntent = CompanionWindowLauncher.buildLaunchIntent(
            context = app,
            pane = SplitCockpitPane.CHAT,
            launchAdjacent = true,
        )
        val controller = Robolectric.buildActivity(CompanionPaneActivity::class.java, launchIntent).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertNull("Cold CompanionPaneActivity must not initialize ViewerHost", app.hostOrNull)
            val _ = composeRule.onNodeWithText(activity.getString(R.string.companion_window_unavailable)).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(activity.getString(R.string.companion_window_open_in_app)).assertIsDisplayed()
            composeRule.onNodeWithTag("companion_pane_panel").assertDoesNotExist()

            val _ = composeRule.onNodeWithText(activity.getString(R.string.companion_window_open_in_app)).performClick()
            composeRule.waitForIdle()

            val started = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Tapping open-in-app must launch MainActivity", started)
            assertEquals(MainActivity::class.java.name, started.component?.className)
            assertNull("Tapping open-in-app from cold companion must keep ViewerHost null", app.hostOrNull)
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }

    @Test
    fun warmLaunchSupportsDualIndependentChatAndInventoryWindowsWithoutWaking3d() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        assertSame(warmHost, app.hostOrNull)
        assertFalse(warmHost.appInForeground.value)

        val chatIntent = CompanionWindowLauncher.buildLaunchIntent(app, SplitCockpitPane.CHAT, launchAdjacent = true)
        val inventoryIntent = CompanionWindowLauncher.buildLaunchIntent(app, SplitCockpitPane.INVENTORY, launchAdjacent = true)

        val chatController = Robolectric.buildActivity(CompanionPaneActivity::class.java, chatIntent).setup()
        var inventoryController: org.robolectric.android.controller.ActivityController<CompanionPaneActivity>? = null
        try {
            Shadows.shadowOf(chatController.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertTrue(warmHost.companionWindowRegistry.isPanePoppedOut(SplitCockpitPane.CHAT.name))
            assertFalse("Warm companion window must not promote appInForeground", warmHost.appInForeground.value)
            assertTrue("Warm companion window must activate uiAudioSurfaceActive", warmHost.uiAudioSurfaceActive.value)
            val _ = composeRule.onNodeWithTag("companion_pane_panel").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("companion_window_dock_back").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("companion_window_close").assertIsDisplayed()

            inventoryController = Robolectric.buildActivity(CompanionPaneActivity::class.java, inventoryIntent).setup()
            Shadows.shadowOf(inventoryController.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertEquals(
                setOf(SplitCockpitPane.CHAT.name, SplitCockpitPane.INVENTORY.name),
                warmHost.companionWindowRegistry.openPanes.value,
            )

            // Closing Chat keeps Inventory active and uiAudioSurfaceActive true.
            val _ = chatController.pause().stop().destroy()
            assertEquals(
                setOf(SplitCockpitPane.INVENTORY.name),
                warmHost.companionWindowRegistry.openPanes.value,
            )
            assertTrue(warmHost.uiAudioSurfaceActive.value)
        } finally {
            val _ = inventoryController?.pause()?.stop()?.destroy()
            if (!chatController.get().isDestroyed) {
                val _ = chatController.pause().stop().destroy()
            }
        }

        assertTrue(warmHost.companionWindowRegistry.openPanes.value.isEmpty())
        assertFalse(warmHost.uiAudioSurfaceActive.value)
    }

    @Test
    fun dockBackActionRequestsDockBackLaunchesMainActivityAndFinishesCompanion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        val intent = CompanionWindowLauncher.buildLaunchIntent(app, SplitCockpitPane.INVENTORY, launchAdjacent = true)
        val controller = Robolectric.buildActivity(CompanionPaneActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertTrue(warmHost.companionWindowRegistry.isPanePoppedOut(SplitCockpitPane.INVENTORY.name))

            val _ = composeRule.onNodeWithTag("companion_window_dock_back").performClick()
            Shadows.shadowOf(activity.mainLooper).idle()
            composeRule.waitForIdle()

            assertEquals(
                SplitCockpitPane.INVENTORY.name,
                warmHost.companionWindowRegistry.pendingDockBackPane.value?.second,
            )
            val started = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Dock back must bring MainActivity forward", started)
            assertEquals(MainActivity::class.java.name, started.component?.className)
            assertEquals(
                SplitCockpitPane.INVENTORY.name,
                started.getStringExtra(CompanionPaneActivity.EXTRA_DOCK_BACK_PANE_KEY),
            )
            assertTrue("Dock back must finish the companion activity", activity.isFinishing)
        } finally {
            val _ = controller.pause().stop().destroy()
        }
    }

    @Test
    fun sessionDisconnectClosesAllOpenCompanionWindows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        val chatController = Robolectric.buildActivity(
            CompanionPaneActivity::class.java,
            CompanionWindowLauncher.buildLaunchIntent(app, SplitCockpitPane.CHAT, launchAdjacent = true),
        ).setup()
        val inventoryController = Robolectric.buildActivity(
            CompanionPaneActivity::class.java,
            CompanionWindowLauncher.buildLaunchIntent(app, SplitCockpitPane.INVENTORY, launchAdjacent = true),
        ).setup()
        try {
            Shadows.shadowOf(chatController.get().mainLooper).idle()
            Shadows.shadowOf(inventoryController.get().mainLooper).idle()
            composeRule.waitForIdle()

            assertEquals(
                setOf(SplitCockpitPane.CHAT.name, SplitCockpitPane.INVENTORY.name),
                warmHost.companionWindowRegistry.openPanes.value,
            )

            warmHost.companionWindowRegistry.closeAllForSessionDisconnect()
            Shadows.shadowOf(chatController.get().mainLooper).idle()
            Shadows.shadowOf(inventoryController.get().mainLooper).idle()

            assertTrue(chatController.get().isFinishing)
            assertTrue(inventoryController.get().isFinishing)
            assertTrue(warmHost.companionWindowRegistry.openPanes.value.isEmpty())
        } finally {
            val _ = chatController.pause().stop().destroy()
            val _ = inventoryController.pause().stop().destroy()
        }
    }

    @Test
    fun launcherFlagsCapabilityGatingAndAllNinePanesRoundTrip() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val compactPhone = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState(),
        )
        val tablet = classifyLinkpointWindowClass(
            widthDp = 1024f,
            heightDp = 768f,
            posture = WindowPostureState(),
        )

        assertFalse(
            "Compact phone outside multi-window should hide pop-out",
            CompanionWindowLauncher.canPopOutCompanionWindow(compactPhone, isInMultiWindowMode = false),
        )
        assertTrue(
            "Compact window already in multi-window mode should allow pop-out",
            CompanionWindowLauncher.canPopOutCompanionWindow(compactPhone, isInMultiWindowMode = true),
        )
        assertTrue(
            "Expanded tablet should allow pop-out",
            CompanionWindowLauncher.canPopOutCompanionWindow(tablet, isInMultiWindowMode = false),
        )

        for (pane in SplitCockpitPane.entries) {
            val intent = CompanionWindowLauncher.buildLaunchIntent(app, pane, launchAdjacent = true)
            assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_DOCUMENT) != 0)
            assertTrue((intent.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK) != 0)
            assertTrue((intent.flags and Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT) != 0)
            assertEquals(pane, CompanionPaneActivity.parsePaneFromIntent(intent))
        }

        val warmHost = app.host
        var focused = false
        warmHost.companionWindowRegistry.registerWindow(
            paneKey = SplitCockpitPane.SEARCH.name,
            token = Any(),
            bringToFront = {
                focused = true
                true
            },
            close = {},
        )
        assertTrue(
            "Duplicate pop-out request must focus existing companion window",
            CompanionWindowLauncher.openOrFocusPane(app, warmHost, SplitCockpitPane.SEARCH, launchAdjacent = true),
        )
        assertTrue(focused)
        warmHost.companionWindowRegistry.closeAllForSessionDisconnect()
    }

    @Test
    fun adaptiveSplitCockpitAndFloaterWindowFrameExposePopOutWhenEnabledAndHideWhenNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val warmHost = app.host
        var splitPopOutClicks = 0
        var floaterPopOutClicks = 0

        val activityController = Robolectric.buildActivity(androidx.activity.ComponentActivity::class.java).setup()
        try {
            activityController.get().setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Box(Modifier.fillMaxSize()) {
                        AdaptiveSplitCockpitPane(
                            host = warmHost,
                            selected = SplitCockpitPane.CHAT,
                            onSelect = {},
                            onCollapse = {},
                            onPopOutToWindow = { splitPopOutClicks++ },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("split_cockpit_pop_out_window").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("split_cockpit_pop_out_window").performClick()
            assertEquals(1, splitPopOutClicks)

            // Hidden when onPopOutToWindow is null (e.g., compact phone).
            activityController.get().setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Box(Modifier.fillMaxSize()) {
                        AdaptiveSplitCockpitPane(
                            host = warmHost,
                            selected = SplitCockpitPane.CHAT,
                            onSelect = {},
                            onCollapse = {},
                            onPopOutToWindow = null,
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("split_cockpit_pop_out_window").assertDoesNotExist()

            // FloaterWindowFrame pop-out button renders and fires callback when provided.
            activityController.get().setContent {
                LinkpointTheme(palette = Palettes.byKey("")) {
                    Box(Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Chat",
                            rect = LpRect(xDp = 16, yDp = 16, widthDp = 460, heightDp = 360),
                            viewport = LpViewport(widthDp = 1280, heightDp = 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                            onPopOutToWindow = { floaterPopOutClicks++ },
                        ) {
                            Text("Body")
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("floater_pop_out_chat").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_pop_out_chat").performClick()
            assertEquals(1, floaterPopOutClicks)
        } finally {
            val _ = activityController.pause().stop().destroy()
        }
    }
}
