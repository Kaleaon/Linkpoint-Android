package app.linkpoint.viewer.update

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.updateSkippedTag
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.SKEUOMORPH_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.update.LoginUpdateRowKind
import app.linkpoint.viewer.ui.update.UpdateGate
import app.linkpoint.viewer.ui.update.loginUpdateRowKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class UpdateGateComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private fun newManagedScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { val _ = managedScopes.add(it) }

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleRelease(tag: String = "v2.0.0.260") = ReleaseInfo(
        tag = tag,
        name = "Linkpoint $tag",
        run = runFromVersion(tag),
        apk = ReleaseAsset(
            name = "Linkpoint-$tag.apk",
            downloadUrl = "https://example.invalid/Linkpoint-$tag.apk",
            sizeBytes = 1024L,
            sha256 = null,
        ),
    )

    private fun createTempApk(app: TestLinkpointApp, name: String = "Linkpoint-test.apk"): File {
        val dir = File(app.cacheDir, "updates").apply { val _ = mkdirs() }
        return File(dir, name).apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    }

    @Test
    fun readyToInstallDialogDisplaysInstallSkipAndLaterButtonsAndLaunchesInstallerOnClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        val launched = mutableListOf<File>()
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
            signerVerifier = { true },
            canRequestInstall = { true },
            launchInstaller = { launched += it },
        )
        val release = sampleRelease()
        val apk = createTempApk(app, "Linkpoint-ready-install.apk")
        controller.setStateForTest(UpdateUiState.ReadyToInstall(release, apk))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        val _ = composeRule.onNodeWithTag("update_ready_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("update_ready_install_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("update_ready_skip_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("update_ready_later_button").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("update_ready_install_button").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(apk), launched)
        assertEquals(UpdateUiState.Idle, controller.state.value)
    }

    @Test
    fun readyToInstallDialogSkipButtonRecordsSkippedTagAndDeletesApk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app).apply { updateSkippedTag = "" }
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val release = sampleRelease("v2.0.0.261")
        val apk = createTempApk(app, "Linkpoint-ready-skip.apk")
        controller.setStateForTest(UpdateUiState.ReadyToInstall(release, apk))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        val _ = composeRule.onNodeWithTag("update_ready_skip_button").performClick()
        composeRule.waitForIdle()

        assertEquals("v2.0.0.261", prefs.updateSkippedTag)
        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertFalse(apk.exists())
    }

    @Test
    fun readyToInstallDialogLaterButtonDismissesAndKeepsApk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app).apply { updateSkippedTag = "" }
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val release = sampleRelease("v2.0.0.262")
        val apk = createTempApk(app, "Linkpoint-ready-later.apk")
        controller.setStateForTest(UpdateUiState.ReadyToInstall(release, apk))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        val _ = composeRule.onNodeWithTag("update_ready_later_button").performClick()
        composeRule.waitForIdle()

        assertEquals("", prefs.updateSkippedTag)
        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertTrue("Later defers the verified APK, it must not be deleted", apk.isFile)
    }

    @Test
    fun loginUpdateRowKindOnlyClaimsStagedUpdates() {
        val release = sampleRelease()
        val apk = File("Linkpoint-test.apk")
        assertEquals(LoginUpdateRowKind.READY, loginUpdateRowKind(UpdateUiState.ReadyToInstall(release, apk), null))
        assertEquals(
            LoginUpdateRowKind.PERMISSION,
            loginUpdateRowKind(UpdateUiState.NeedsInstallPermission(release, apk), null),
        )
        assertEquals(
            LoginUpdateRowKind.DOWNLOADING,
            loginUpdateRowKind(UpdateUiState.Downloading(release, 1L, 2L), null),
        )
        assertEquals(LoginUpdateRowKind.DEFERRED, loginUpdateRowKind(UpdateUiState.Idle, release.tag))
        assertEquals(LoginUpdateRowKind.NONE, loginUpdateRowKind(UpdateUiState.Idle, null))
        assertEquals(LoginUpdateRowKind.NONE, loginUpdateRowKind(UpdateUiState.Checking, release.tag))
        assertEquals(
            LoginUpdateRowKind.NONE,
            loginUpdateRowKind(UpdateUiState.Available(release, "2.0.0"), null),
        )
        assertEquals(LoginUpdateRowKind.NONE, loginUpdateRowKind(UpdateUiState.UpToDate("2.0.0"), null))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun downloadingDialogStaysOpenOnEscapeKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val release = sampleRelease("v2.0.0.263")
        val downloadingState = UpdateUiState.Downloading(release = release, downloaded = 512L, total = 1024L)
        controller.setStateForTest(downloadingState)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("update_downloading_dialog").assertIsDisplayed()
        val _ = composeRule.onNode(isHeading() and isFocusable()).performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(downloadingState, controller.state.value)
        val _ = composeRule.onNodeWithTag("update_downloading_dialog").assertIsDisplayed()
    }

    @Test
    fun downloadingDialogDelegatesToThemedLinearProgressIndicatorUnderSkeuomorph() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val release = sampleRelease("v2.0.0.264")
        controller.setStateForTest(UpdateUiState.Downloading(release = release, downloaded = 512L, total = 1024L))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }, layout = LayoutPacks.SKEUOMORPH) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("update_progress").assertIsDisplayed()
        assertEquals(
            ProgressBarRangeInfo(current = 0.5f, range = 0f..1f),
            composeRule.onNodeWithTag("update_progress").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(1)

        // Indeterminate download (total == 0) also renders Skeuomorph themed progress indicator
        controller.setStateForTest(UpdateUiState.Downloading(release = release, downloaded = 0L, total = 0L))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun downloadingDialogDoesNotMountSkeuomorphRendererUnderDefaultPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = MutableStateFlow(true),
            notificationPoster = object : UpdateNotificationPoster {
                override fun postReadyToInstall(release: ReleaseInfo) = Unit
                override fun cancel() = Unit
            },
            ioDispatcher = Dispatchers.Unconfined,
        )
        val release = sampleRelease("v2.0.0.265")
        controller.setStateForTest(UpdateUiState.Downloading(release = release, downloaded = 256L, total = 1024L))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                UpdateGate(controller = controller, runAutoCheck = false)
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("update_progress").assertIsDisplayed()
        composeRule.onAllNodesWithTag(SKEUOMORPH_LINEAR_PROGRESS_TAG, useUnmergedTree = true)
            .assertCountEquals(0)
    }
}
