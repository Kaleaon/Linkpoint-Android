package app.linkpoint.viewer.update

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.updateDeferredInstall
import app.linkpoint.viewer.data.updateLastCheckMs
import app.linkpoint.viewer.data.updateSkippedTag
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class UpdateControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val managedScopes = ArrayList<CoroutineScope>()
    private lateinit var app: TestLinkpointApp
    private lateinit var prefs: Prefs
    private val fakeApkBytes = "fake-apk-payload".toByteArray(Charsets.UTF_8)

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private fun newManagedScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also { val _ = managedScopes.add(it) }

    private class RecordingNotificationPoster : UpdateNotificationPoster {
        val postedReleases = mutableListOf<ReleaseInfo>()
        var cancelCount = 0

        override fun postReadyToInstall(release: ReleaseInfo) {
            postedReleases += release
        }

        override fun cancel() {
            cancelCount++
        }
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        prefs = Prefs(app)
        prefs.updateLastCheckMs = 0L
        prefs.updateSkippedTag = ""
        prefs.updateDeferredInstall = ""
        val _ = File(app.cacheDir, "updates").deleteRecursively()
    }

    private fun sampleRelease(
        tag: String = "v2.0.0.250",
        assetName: String = "Linkpoint-$tag.apk",
        downloadUrl: String = "https://github.com/Kaleaon/Linkpoint-Android/releases/download/$tag/Linkpoint-$tag.apk",
        sizeBytes: Long = fakeApkBytes.size.toLong(),
        sha256: String? = UpdateSigner.sha256Hex(fakeApkBytes),
    ) = ReleaseInfo(
        tag = tag,
        name = "Linkpoint $tag",
        run = runFromVersion(tag),
        apk = ReleaseAsset(
            name = assetName,
            downloadUrl = downloadUrl,
            sizeBytes = sizeBytes,
            sha256 = sha256,
        ),
    )

    private fun fakeChecker(payload: ByteArray = fakeApkBytes): UpdateChecker {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        return UpdateChecker(
            client = client,
            latestUrl = UpdateChecker.LATEST_RELEASE_URL,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    private fun buildController(
        appInForeground: MutableStateFlow<Boolean>,
        poster: RecordingNotificationPoster = RecordingNotificationPoster(),
        checker: UpdateChecker = fakeChecker(),
        signerValid: Boolean = true,
        canRequestInstall: () -> Boolean = { true },
        launchedApks: MutableList<File> = mutableListOf(),
        doNotDisturb: MutableStateFlow<Boolean> = MutableStateFlow(false),
        notifyAppUpdates: MutableStateFlow<Boolean> = MutableStateFlow(true),
    ): UpdateController = UpdateController(
        app = app,
        prefs = prefs,
        scope = newManagedScope(),
        appInForeground = appInForeground,
        checker = checker,
        notificationPoster = poster,
        ioDispatcher = Dispatchers.Unconfined,
        signerVerifier = { signerValid },
        canRequestInstall = canRequestInstall,
        launchInstaller = { launchedApks += it },
        doNotDisturb = doNotDisturb,
        notifyAppUpdates = notifyAppUpdates,
    )

    @Test
    fun `completing download in background transitions to ReadyToInstall skips launchInstall and posts notification`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        val state = controller.state.value
        assertTrue("Expected ReadyToInstall but was $state", state is UpdateUiState.ReadyToInstall)
        val ready = state as UpdateUiState.ReadyToInstall
        assertEquals(release, ready.release)
        assertTrue("Downloaded APK must exist", ready.apk.isFile)
        assertTrue("launchInstall must not run while backgrounded", launched.isEmpty())
        assertEquals(listOf(release), poster.postedReleases)
    }

    @Test
    fun `completing download in foreground asks before installing without posting notification`() {
        val foreground = MutableStateFlow(true)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        val state = controller.state.value
        assertTrue("Expected ReadyToInstall but was $state", state is UpdateUiState.ReadyToInstall)
        assertEquals(release, (state as UpdateUiState.ReadyToInstall).release)
        assertTrue("Installer must wait for the explicit Install tap", launched.isEmpty())
        assertTrue(poster.postedReleases.isEmpty())

        controller.installReady()

        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertEquals(1, launched.size)
    }

    @Test
    fun `cancelDownload returns to Available and is a no-op when not downloading`() {
        val controller = buildController(appInForeground = MutableStateFlow(true))
        val release = sampleRelease()
        controller.setStateForTest(UpdateUiState.Downloading(release, 10L, 100L))

        controller.cancelDownload()

        val state = controller.state.value
        assertTrue("Expected Available but was $state", state is UpdateUiState.Available)
        assertEquals(release, (state as UpdateUiState.Available).release)

        controller.cancelDownload()
        assertTrue(controller.state.value is UpdateUiState.Available)
    }

    @Test
    fun `cancelling checker download deletes partial and throws CancellationException`(): Unit = runBlocking {
        val entered = CountDownLatch(1)
        val releaseLatch = CountDownLatch(1)
        val firstChunk = "partial".toByteArray(Charsets.UTF_8)
        val body = object : ResponseBody() {
            override fun contentType() = "application/vnd.android.package-archive".toMediaType()

            override fun contentLength(): Long = firstChunk.size + 100L

            override fun source(): BufferedSource {
                val buffer = Buffer().write(firstChunk)
                val source = object : Source {
                    override fun read(sink: Buffer, byteCount: Long): Long {
                        if (buffer.size > 0) return buffer.read(sink, byteCount)
                        entered.countDown()
                        val _ = releaseLatch.await(5, TimeUnit.SECONDS)
                        return -1
                    }

                    override fun timeout(): Timeout = Timeout.NONE

                    override fun close() {}
                }
                return source.buffer()
            }
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()
        // Dedicated executor thread for the blocking read, not a real dispatcher
        // (guardrail); latch semantics unchanged.
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-update-download-io").apply { isDaemon = true }
        }
        val ioDispatcher = ioExecutor.asCoroutineDispatcher()
        val checker = UpdateChecker(
            client = client,
            latestUrl = UpdateChecker.LATEST_RELEASE_URL,
            versionName = "2.0.0",
            ioDispatcher = ioDispatcher,
        )
        val release = sampleRelease(sizeBytes = firstChunk.size + 100L, sha256 = null)
        val dest = File(app.cacheDir, "updates/cancel-test.apk")
        val deferred = async(ioDispatcher) { checker.download(release.apk!!, dest) { _, _ -> } }
        assertTrue("download must reach the blocking read", entered.await(5, TimeUnit.SECONDS))
        deferred.cancel()
        releaseLatch.countDown()
        val error = runCatching { deferred.await() }.exceptionOrNull()
        assertTrue("Expected CancellationException but was $error", error is kotlinx.coroutines.CancellationException)
        assertFalse("partial APK must be deleted", dest.exists())
        ioExecutor.shutdownNow()
    }

    @Test
    fun `signer mismatch deletes APK and never enters ReadyToInstall or posts notification`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            signerValid = false,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        assertEquals(
            UiText.StringResource(ViewerHostR.string.shell_update_failed_signer_mismatch),
            (controller.state.value as UpdateUiState.Failed).message,
        )
        assertTrue(launched.isEmpty())
        assertTrue(poster.postedReleases.isEmpty())
        val expectedFile = File(File(app.cacheDir, "updates"), release.apk!!.name)
        assertFalse("Unverified APK must be deleted", expectedFile.exists())
    }

    @Test
    fun `checkAuto preserves APK held by ReadyToInstall while dismiss defers it and cancels notification`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val controller = buildController(appInForeground = foreground, poster = poster)
        val release = sampleRelease()

        controller.downloadAndInstall(release)
        val ready = controller.state.value as UpdateUiState.ReadyToInstall
        val apk = ready.apk
        assertTrue(apk.isFile)

        // Trigger checkAuto with throttle expired; APK and state must remain intact.
        prefs.updateLastCheckMs = 0L
        controller.checkAuto(nowMs = UpdateController.AUTO_CHECK_INTERVAL_MS * 2)
        assertTrue("APK must not be pruned by checkAuto while ReadyToInstall", apk.isFile)
        assertEquals(ready, controller.state.value)

        val cancelsBeforeDismiss = poster.cancelCount
        controller.dismiss()
        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertTrue("Verified APK must be kept on dismiss (deferred install)", apk.isFile)
        assertTrue("Deferral must be persisted", prefs.updateDeferredInstall.contains(release.tag))
        assertTrue("Notification must be cancelled on dismiss", poster.cancelCount > cancelsBeforeDismiss)

        // Next launch (fresh controller, same prefs): the deferred APK re-surfaces
        // as ReadyToInstall without any re-download.
        val relaunched = buildController(appInForeground = MutableStateFlow(true))
        relaunched.checkAuto(nowMs = UpdateController.AUTO_CHECK_INTERVAL_MS * 2)
        val restored = relaunched.state.value
        assertTrue("Expected restored ReadyToInstall but was $restored", restored is UpdateUiState.ReadyToInstall)
        assertEquals(release, (restored as UpdateUiState.ReadyToInstall).release)
        assertEquals(apk, restored.apk)
    }

    @Test
    fun `deferred install with signer mismatch on restore deletes APK and fails`() {
        val controller = buildController(appInForeground = MutableStateFlow(false))
        val release = sampleRelease("v2.0.0.252")
        controller.downloadAndInstall(release)
        val apk = (controller.state.value as UpdateUiState.ReadyToInstall).apk
        controller.dismiss()
        assertTrue(apk.isFile)

        val relaunched = buildController(
            appInForeground = MutableStateFlow(true),
            signerValid = false,
        )
        relaunched.checkAuto(nowMs = UpdateController.AUTO_CHECK_INTERVAL_MS * 2)
        assertTrue(relaunched.state.value is UpdateUiState.Failed)
        assertFalse("Signer-mismatched deferred APK must be deleted", apk.exists())
        assertEquals("", prefs.updateDeferredInstall)
    }

    @Test
    fun `deferred tag is readable after dismiss and installDeferred launches after restart`() {
        val controller = buildController(appInForeground = MutableStateFlow(false))
        val release = sampleRelease("v2.0.0.254")
        controller.downloadAndInstall(release)
        val apk = (controller.state.value as UpdateUiState.ReadyToInstall).apk
        controller.dismiss()
        assertEquals(release.tag, controller.deferredInstallTag())

        // Process restart: fresh controller, same prefs; the login row tap
        // restores (signer re-verified) and launches without re-download.
        val launched = mutableListOf<File>()
        val relaunched = buildController(
            appInForeground = MutableStateFlow(true),
            launchedApks = launched,
        )
        assertEquals(release.tag, relaunched.deferredInstallTag())
        relaunched.installDeferred()
        assertEquals(listOf(apk), launched)
        assertEquals(UpdateUiState.Idle, relaunched.state.value)
        assertEquals("", prefs.updateDeferredInstall)
        assertNull(relaunched.deferredInstallTag())
    }

    @Test
    fun `deferred install for a skipped tag clears itself and its APK on restore`() {
        val controller = buildController(appInForeground = MutableStateFlow(false))
        val release = sampleRelease("v2.0.0.253")
        controller.downloadAndInstall(release)
        val apk = (controller.state.value as UpdateUiState.ReadyToInstall).apk
        controller.dismiss()
        prefs.updateSkippedTag = release.tag

        val relaunched = buildController(appInForeground = MutableStateFlow(true))
        relaunched.checkAuto(nowMs = UpdateController.AUTO_CHECK_INTERVAL_MS * 2)
        assertFalse(relaunched.state.value is UpdateUiState.ReadyToInstall)
        assertFalse("Stale deferred APK must be deleted", apk.exists())
        assertEquals("", prefs.updateDeferredInstall)
    }

    @Test
    fun `skip deletes APK held by ReadyToInstall records skipped tag and cancels notification`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val controller = buildController(appInForeground = foreground, poster = poster)
        val release = sampleRelease("v2.0.0.251")

        controller.downloadAndInstall(release)
        val apk = (controller.state.value as UpdateUiState.ReadyToInstall).apk
        assertTrue(apk.isFile)

        val cancelsBeforeSkip = poster.cancelCount
        controller.skip(release)
        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertEquals("v2.0.0.251", prefs.updateSkippedTag)
        assertFalse("APK must be deleted on skip", apk.exists())
        assertTrue("Notification must be cancelled on skip", poster.cancelCount > cancelsBeforeSkip)
    }

    @Test
    fun `installReady in foreground launches installer and cancels notification`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)
        val ready = controller.state.value as UpdateUiState.ReadyToInstall

        foreground.value = true
        val cancelsBeforeInstall = poster.cancelCount
        controller.installReady()

        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertEquals(listOf(ready.apk), launched)
        assertTrue(poster.cancelCount > cancelsBeforeInstall)
    }

    @Test
    fun `installReady in foreground transitions to NeedsInstallPermission when install grant missing`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            canRequestInstall = { false },
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)
        val ready = controller.state.value as UpdateUiState.ReadyToInstall

        foreground.value = true
        val cancelsBeforeInstall = poster.cancelCount
        controller.installReady()

        assertEquals(UpdateUiState.NeedsInstallPermission(release, ready.apk), controller.state.value)
        assertTrue(launched.isEmpty())
        assertTrue(poster.cancelCount > cancelsBeforeInstall)
    }

    @Test
    fun `installReady fails cleanly when APK file was removed before launch`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)
        val ready = controller.state.value as UpdateUiState.ReadyToInstall
        assertTrue(ready.apk.delete())

        foreground.value = true
        controller.installReady()

        assertTrue(controller.state.value is UpdateUiState.Failed)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun `tapping notification before onStart defers installer launch until onAppForegrounded`() {
        val foreground = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)
        val ready = controller.state.value as UpdateUiState.ReadyToInstall

        // Notification tap arrives in onNewIntent/onCreate before onStart flips appInForeground.
        controller.onInstallNotificationTapped()
        assertTrue("Must not launch while appInForeground is still false", launched.isEmpty())

        // Activity.onStart flips appInForeground to true and notifies UpdateController.
        foreground.value = true
        controller.onAppForegrounded()

        assertEquals(listOf(ready.apk), launched)
        assertEquals(UpdateUiState.Idle, controller.state.value)
    }

    @Test
    fun `android notification poster posts on app_updates channel when permitted and skips silently when denied`() {
        val nm = app.getSystemService(NotificationManager::class.java)
        assertNotNull(nm)
        val shadowNm = shadowOf(nm)
        val poster = AndroidUpdateNotificationPoster(app)
        val release = sampleRelease("v2.0.0.255")

        // Denied: no crash, no notification posted.
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        poster.postReadyToInstall(release)
        assertNull(shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID))

        // Granted: versioned channel registered and notification posted with MainActivity install intent.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        poster.postReadyToInstall(release)
        val posted = shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID)
        assertNotNull("Expected update-ready notification to be posted", posted)
        assertEquals(UpdateNotifications.channelId(), posted.channelId)
        val contentIntent = shadowOf(posted.contentIntent).savedIntent
        assertTrue(UpdateNotifications.isInstallReadyIntent(contentIntent))

        // Clearing intent removes the action/extra.
        val copy = Intent(contentIntent)
        UpdateNotifications.clearFromIntent(copy)
        assertFalse(UpdateNotifications.isInstallReadyIntent(copy))

        // Cancel removes posted notification.
        poster.cancel()
        assertNull(shadowNm.getNotification(UpdateNotifications.NOTIFICATION_ID))
    }

    @Test
    fun `downloadAndInstall rejects traversal asset names without creating files outside updatesDir`() {
        val requests = AtomicInteger(0)
        val countingClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val checker = UpdateChecker(
            client = countingClient,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val controller = buildController(
            appInForeground = MutableStateFlow(true),
            checker = checker,
        )

        val escapedTarget = File(app.cacheDir, "escaped.apk")
        val _ = escapedTarget.delete()
        controller.downloadAndInstall(sampleRelease(assetName = "../escaped.apk"))
        assertEquals(
            UiText.StringResource(ViewerHostR.string.shell_update_failed_invalid_file_name),
            (controller.state.value as UpdateUiState.Failed).message,
        )
        assertFalse("Traversal must not create file outside updatesDir", escapedTarget.exists())

        val nestedTarget = File(File(app.cacheDir, "updates"), "sub/dir.apk")
        controller.downloadAndInstall(sampleRelease(assetName = "sub/dir.apk"))
        assertTrue(controller.state.value is UpdateUiState.Failed)
        assertFalse("Subdirectory asset name must not create nested file", nestedTarget.exists())
        assertEquals("Unsafe filenames must be rejected before hitting network", 0, requests.get())
    }

    @Test
    fun `downloadAndInstall rejects non-HTTPS and untrusted host asset URLs`() {
        val controller = buildController(appInForeground = MutableStateFlow(true))

        for (badUrl in listOf(
            "http://github.com/Kaleaon/Linkpoint-Android/releases/download/v2.0.0.250/Linkpoint.apk",
            "https://evil.example/Linkpoint.apk",
        )) {
            controller.downloadAndInstall(sampleRelease(downloadUrl = badUrl))
            assertTrue("Expected Failed state for $badUrl", controller.state.value is UpdateUiState.Failed)
            val updatesDir = File(app.cacheDir, "updates")
            assertTrue(
                "No APK file should be created for rejected URL $badUrl",
                updatesDir.listFiles().orEmpty().isEmpty(),
            )
        }
    }

    @Test
    fun `UpdateChecker follows allowlisted HTTPS GitHub redirects up to 3 hops and blocks excess hops`() = runBlocking {
        val hopClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                when (url) {
                    "https://github.com/Kaleaon/Linkpoint-Android/releases/download/v2.0.0.250/Linkpoint.apk" -> {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "https://objects.githubusercontent.com/hop1/Linkpoint.apk")
                            .body(ByteArray(0).toResponseBody(null))
                            .build()
                    }

                    "https://objects.githubusercontent.com/hop1/Linkpoint.apk" -> {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "https://release-assets.githubusercontent.com/hop2/Linkpoint.apk")
                            .body(ByteArray(0).toResponseBody(null))
                            .build()
                    }

                    else -> {
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                            .build()
                    }
                }
            }
            .build()
        val checker = UpdateChecker(
            client = hopClient,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val dest = File(File(app.cacheDir, "updates"), "redirect-ok.apk")
        val asset = sampleRelease(
            downloadUrl = "https://github.com/Kaleaon/Linkpoint-Android/releases/download/v2.0.0.250/Linkpoint.apk",
        ).apk!!
        val okResult = checker.download(asset, dest) { _, _ -> }
        assertTrue("Expected valid GitHub CDN redirect to succeed: $okResult", okResult.isSuccess)
        assertTrue(dest.isFile)

        // 4 redirects must fail (MAX_REDIRECTS = 3).
        val loopCount = AtomicInteger(0)
        val loopClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val n = loopCount.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "https://objects.githubusercontent.com/hop$n/Linkpoint.apk")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()
        val loopChecker = UpdateChecker(
            client = loopClient,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val tooManyDest = File(File(app.cacheDir, "updates"), "too-many-hops.apk")
        val tooManyResult = loopChecker.download(asset, tooManyDest) { _, _ -> }
        assertTrue("Expected >3 redirects to fail", tooManyResult.isFailure)
        assertFalse(tooManyDest.exists())
    }

    @Test
    fun `UpdateChecker blocks redirects to private IPs untrusted hosts and HTTP downgrades`() = runBlocking {
        val blockedTargets = listOf(
            "https://127.0.0.1/secret.apk",
            "https://169.254.169.254/latest/meta-data",
            "https://evil.example/Linkpoint.apk",
            "http://objects.githubusercontent.com/downgrade.apk",
        )
        for (target in blockedTargets) {
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(302)
                        .message("Found")
                        .header("Location", target)
                        .body(ByteArray(0).toResponseBody(null))
                        .build()
                }
                .build()
            val checker = UpdateChecker(
                client = client,
                versionName = "2.0.0",
                ioDispatcher = Dispatchers.Unconfined,
            )
            val dest = File(File(app.cacheDir, "updates"), "blocked-redirect.apk")
            val result = checker.download(sampleRelease().apk!!, dest) { _, _ -> }
            assertTrue("Expected redirect to $target to be blocked", result.isFailure)
            assertTrue(
                "Expected EndpointBlockedException for $target, got ${result.exceptionOrNull()}",
                result.exceptionOrNull() is EndpointBlockedException,
            )
            assertFalse(dest.exists())
        }
    }

    @Test
    fun `UpdateChecker blocks DNS resolution to loopback IP under PUBLIC_ONLY EndpointPolicy`() = runBlocking {
        val policy = EndpointPolicy.withResolver(allowsLocal = false) {
            listOf(InetAddress.getByName("127.0.0.1"))
        }
        val checker = UpdateChecker(
            endpointPolicy = policy,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val dest = File(File(app.cacheDir, "updates"), "dns-rebind.apk")
        val result = checker.download(sampleRelease().apk!!, dest) { _, _ -> }
        assertTrue("Expected private DNS resolution to be blocked", result.isFailure)
        assertTrue(
            "Expected EndpointBlockedException, got ${result.exceptionOrNull()}",
            result.exceptionOrNull() is EndpointBlockedException,
        )
        assertFalse(dest.exists())
    }

    @Test
    fun `UpdateChecker rejects oversized metadata responses and oversized download streams`() = runBlocking {
        val oversizedJson = """{"tag_name":"v2.0.0.250","body":"${"x".repeat(2048)}","assets":[]}"""
        val metadataClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(oversizedJson.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val metadataChecker = UpdateChecker(
            client = metadataClient,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
            maxMetadataBytes = 256,
        )
        assertNull("Oversized metadata response must return null", metadataChecker.fetchLatest())

        // Streaming response with unknown Content-Length (-1) exceeding maxDownloadBytes.
        val oversizedBytes = ByteArray(1024) { 0x42 }
        val unknownLengthBody = object : ResponseBody() {
            override fun contentType() = "application/vnd.android.package-archive".toMediaType()
            override fun contentLength(): Long = -1L
            override fun source(): BufferedSource = Buffer().write(oversizedBytes)
        }
        val streamClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(unknownLengthBody)
                    .build()
            }
            .build()
        val streamChecker = UpdateChecker(
            client = streamClient,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
            maxDownloadBytes = 256L,
        )
        val dest = File(File(app.cacheDir, "updates"), "oversized.apk")
        val asset = sampleRelease(sizeBytes = -1L, sha256 = null).apk!!
        val result = streamChecker.download(asset, dest) { _, _ -> }
        assertTrue("Oversized download stream must fail", result.isFailure)
        assertFalse("Partial oversized download must be deleted", dest.exists())
    }

    @Test
    fun `background update download skips notification when Do Not Disturb is active but keeps ReadyToInstall`() {
        val foreground = MutableStateFlow(false)
        val dnd = MutableStateFlow(true)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
            doNotDisturb = dnd,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        val state = controller.state.value
        assertTrue("Expected ReadyToInstall but was $state", state is UpdateUiState.ReadyToInstall)
        assertEquals(release, (state as UpdateUiState.ReadyToInstall).release)
        assertTrue(launched.isEmpty())
        assertTrue("DND must suppress background update notification", poster.postedReleases.isEmpty())
    }

    @Test
    fun `background update download skips notification when notifyAppUpdates is disabled but keeps ReadyToInstall`() {
        val foreground = MutableStateFlow(false)
        val notifyUpdates = MutableStateFlow(false)
        val poster = RecordingNotificationPoster()
        val launched = mutableListOf<File>()
        val controller = buildController(
            appInForeground = foreground,
            poster = poster,
            launchedApks = launched,
            notifyAppUpdates = notifyUpdates,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        val state = controller.state.value
        assertTrue("Expected ReadyToInstall but was $state", state is UpdateUiState.ReadyToInstall)
        assertEquals(release, (state as UpdateUiState.ReadyToInstall).release)
        assertTrue(launched.isEmpty())
        assertTrue("Disabling notifyAppUpdates must suppress background update notification", poster.postedReleases.isEmpty())
    }

    @Test
    fun `UpdateChecker rejects download before HTTP or file write when allocatable space is insufficient`() = runBlocking {
        val networkCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val _ = networkCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val reclaimRequests = mutableListOf<Long>()
        val checker = UpdateChecker(
            client = client,
            latestUrl = UpdateChecker.LATEST_RELEASE_URL,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
            freeSpaceProvider = { 10L * 1024L * 1024L },
            reclaimSpace = { deficit ->
                reclaimRequests += deficit
                0L
            },
            minFreeDiskBytesProvider = { 32L * 1024L * 1024L },
            installerStagingHeadroomBytes = 64L * 1024L * 1024L,
        )
        val dest = File(File(app.cacheDir, "updates"), "low-space.apk")
        val asset = sampleRelease().apk!!

        val result = checker.download(asset, dest) { _, _ -> }

        assertTrue("Download must fail when allocatable space is insufficient", result.isFailure)
        val err = result.exceptionOrNull() as? UpdateDownloadException
        assertNotNull("Expected UpdateDownloadException", err)
        assertTrue(
            "Expected InsufficientStorage kind but was ${err?.kind}",
            err?.kind is UpdateDownloadException.Kind.InsufficientStorage,
        )
        assertEquals("Must trigger exactly one bounded reclamation pass", 1, reclaimRequests.size)
        assertEquals("Must abort before opening network request", 0, networkCalls.get())
        assertFalse("Must not create partial APK file", dest.exists())
    }

    @Test
    fun `UpdateChecker succeeds after bounded reclamation frees enough storage`() = runBlocking {
        var availableBytes = 20L * 1024L * 1024L
        val reclaimCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val checker = UpdateChecker(
            client = client,
            latestUrl = UpdateChecker.LATEST_RELEASE_URL,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
            freeSpaceProvider = { availableBytes },
            reclaimSpace = { deficit ->
                val _ = reclaimCalls.incrementAndGet()
                availableBytes += deficit + 1024L * 1024L
                deficit + 1024L * 1024L
            },
            minFreeDiskBytesProvider = { 32L * 1024L * 1024L },
            installerStagingHeadroomBytes = 64L * 1024L * 1024L,
        )
        val dest = File(File(app.cacheDir, "updates"), "reclaimed-ok.apk")
        val asset = sampleRelease().apk!!

        val result = checker.download(asset, dest) { _, _ -> }

        assertTrue("Download must succeed after reclamation frees enough bytes", result.isSuccess)
        assertEquals(1, reclaimCalls.get())
        assertTrue("Downloaded APK must exist", dest.isFile)
    }

    @Test
    fun `UpdateController surfaces localized insufficient storage Failed state without partial file`() {
        val foreground = MutableStateFlow(true)
        val networkCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val _ = networkCalls.incrementAndGet()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakeApkBytes.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()
        val checker = UpdateChecker(
            client = client,
            latestUrl = UpdateChecker.LATEST_RELEASE_URL,
            versionName = "2.0.0",
            ioDispatcher = Dispatchers.Unconfined,
        )
        val reclaimCalls = AtomicInteger(0)
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = foreground,
            checker = checker,
            notificationPoster = RecordingNotificationPoster(),
            ioDispatcher = Dispatchers.Unconfined,
            signerVerifier = { true },
            canRequestInstall = { true },
            launchInstaller = {},
            freeSpaceProvider = { 8L * 1024L * 1024L },
            reclaimSpace = {
                val _ = reclaimCalls.incrementAndGet()
                0L
            },
            minFreeDiskBytesProvider = { 32L * 1024L * 1024L },
            installerStagingHeadroomBytes = 64L * 1024L * 1024L,
        )
        val release = sampleRelease()

        controller.downloadAndInstall(release)

        val state = controller.state.value
        assertTrue("Expected Failed state but was $state", state is UpdateUiState.Failed)
        val failed = state as UpdateUiState.Failed
        val rendered = failed.message.asString(app)
        assertTrue(
            "Expected localized insufficient-storage message but was: $rendered",
            rendered.contains("Not enough free storage"),
        )
        assertEquals(1, reclaimCalls.get())
        assertEquals("Must not hit network when pre-flight fails", 0, networkCalls.get())
        val expectedFile = File(File(app.cacheDir, "updates"), release.apk!!.name)
        assertFalse("Must not leave any partial APK file behind", expectedFile.exists())
    }

    @Test
    fun `UpdateController succeeds after bounded reclamation frees enough storage`() {
        val foreground = MutableStateFlow(true)
        var availableBytes = 10L * 1024L * 1024L
        val reclaimCalls = AtomicInteger(0)
        val launched = mutableListOf<File>()
        val controller = UpdateController(
            app = app,
            prefs = prefs,
            scope = newManagedScope(),
            appInForeground = foreground,
            checker = fakeChecker(),
            notificationPoster = RecordingNotificationPoster(),
            ioDispatcher = Dispatchers.Unconfined,
            signerVerifier = { true },
            canRequestInstall = { true },
            launchInstaller = { launched += it },
            freeSpaceProvider = { availableBytes },
            reclaimSpace = { deficit ->
                val _ = reclaimCalls.incrementAndGet()
                availableBytes += deficit + 4L * 1024L * 1024L
                deficit + 4L * 1024L * 1024L
            },
            minFreeDiskBytesProvider = { 32L * 1024L * 1024L },
            installerStagingHeadroomBytes = 64L * 1024L * 1024L,
        )

        controller.downloadAndInstall(sampleRelease())

        assertEquals(1, reclaimCalls.get())
        assertTrue(controller.state.value is UpdateUiState.ReadyToInstall)
        assertTrue("Installer must wait for the explicit Install tap", launched.isEmpty())

        controller.installReady()

        assertEquals(UpdateUiState.Idle, controller.state.value)
        assertEquals(1, launched.size)
    }

    @Test
    fun `reclaimUpdateApks deletes idle APKs while protecting ReadyToInstall and NeedsInstallPermission APKs`() {
        val foreground = MutableStateFlow(false)
        val controller = buildController(appInForeground = foreground)
        val updatesDir = File(app.cacheDir, "updates").apply { val _ = mkdirs() }
        val staleApk = File(updatesDir, "Linkpoint-old.apk").apply {
            writeBytes(ByteArray(4096) { 1 })
            val _ = setLastModified(1_000L)
        }
        val activeApk = File(updatesDir, "Linkpoint-active.apk").apply {
            writeBytes(ByteArray(8192) { 2 })
            val _ = setLastModified(2_000L)
        }
        val release = sampleRelease(tag = "v2.0.0.299", assetName = "Linkpoint-active.apk")
        controller.setStateForTest(UpdateUiState.ReadyToInstall(release, activeApk))

        assertEquals(4096L + 8192L, controller.cachedUpdateBytes())
        val purged = controller.reclaimUpdateApks(Long.MAX_VALUE)
        assertEquals(1, purged.filesRemoved)
        assertEquals(4096L, purged.bytesFreed)
        assertFalse("Idle APK must be reclaimed", staleApk.exists())
        assertTrue("ReadyToInstall APK must be preserved", activeApk.isFile)

        // NeedsInstallPermission must also be protected.
        controller.setStateForTest(UpdateUiState.NeedsInstallPermission(release, activeApk))
        val purgedAgain = controller.reclaimUpdateApks(Long.MAX_VALUE)
        assertEquals(0, purgedAgain.filesRemoved)
        assertTrue("NeedsInstallPermission APK must be preserved", activeApk.isFile)
    }
}
