package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.world.NativeJ2kDecoder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ViewerHostTelemetryResetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application
    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        J2kDecoder.resetTelemetry()
        NativeJ2kDecoder.resetTelemetry()
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        J2kDecoder.resetTelemetry()
        NativeJ2kDecoder.resetTelemetry()
    }

    private fun createHost(
        name: String,
        dispatcher: TestDispatcher,
    ): ViewerHost {
        val sp = app.getSharedPreferences("telemetry_reset_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(
            app = app,
            prefs = Prefs(sp),
            scopeDispatcher = dispatcher,
            persistenceIoDispatcher = dispatcher,
        )
        createdHosts += host
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedJ2kTelemetry() {
        val j2kBytes = J2kEncoder.encodeCodestream(
            pixels = ByteArray(8 * 8 * 3) { 0x42 },
            width = 8,
            height = 8,
            components = 3,
        )
        val decoded = J2kDecoder.decode(j2kBytes)
        assertEquals(8, decoded.width)

        val nativeDecoded = NativeJ2kDecoder.decodeWithTiming(
            bytes = j2kBytes,
            discardLevels = 0,
            maxSourcePixels = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
        ) { _, _, _, outMeta ->
            outMeta[0] = 0
            outMeta[1] = 8
            outMeta[2] = 8
            outMeta[3] = 3
            ByteArray(8 * 8 * 3) { 0x24 }
        }
        assertNotNull(nativeDecoded)
    }

    @Test
    fun regionTransitionResetsJ2kAndNativeJ2kTelemetryWhileInitialRegionPreservesIt() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("region_transition", dispatcher)
        scheduler.runCurrent()

        seedJ2kTelemetry()
        assertTrue(J2kDecoder.telemetrySnapshot().decodeCount > 0L)
        assertTrue(NativeJ2kDecoder.telemetrySnapshot().decodeCount > 0L)

        // Initial region emission (null -> RegionA) must preserve startup decode telemetry.
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "RegionA", access = 21, handle = 1001L),
        )
        scheduler.runCurrent()
        assertTrue(J2kDecoder.telemetrySnapshot().decodeCount > 0L)
        assertTrue(NativeJ2kDecoder.telemetrySnapshot().decodeCount > 0L)

        // Same region re-emission must preserve telemetry.
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "RegionA", access = 21, handle = 1001L, waterHeight = 21f),
        )
        scheduler.runCurrent()
        assertTrue(J2kDecoder.telemetrySnapshot().decodeCount > 0L)
        assertTrue(NativeJ2kDecoder.telemetrySnapshot().decodeCount > 0L)

        // Region handle transition (RegionA -> RegionB) must reset both decoders.
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "RegionB", access = 21, handle = 2002L),
        )
        scheduler.runCurrent()
        val j2kAfterRegionChange = J2kDecoder.telemetrySnapshot()
        assertEquals(0L, j2kAfterRegionChange.decodeCount)
        assertEquals(0L, j2kAfterRegionChange.nativeDecodeCount)
        assertNull(j2kAfterRegionChange.meanDecodeMs)
        assertNull(j2kAfterRegionChange.lastDecodeMs)
        assertNull(j2kAfterRegionChange.maxDecodeMs)

        val nativeAfterRegionChange = NativeJ2kDecoder.telemetrySnapshot()
        assertEquals(0L, nativeAfterRegionChange.decodeCount)
        assertEquals(0L, nativeAfterRegionChange.failureCount)
        assertNull(nativeAfterRegionChange.meanDecodeMs)
        assertNull(nativeAfterRegionChange.lastDecodeMs)
        assertNull(nativeAfterRegionChange.maxDecodeMs)
    }

    @Test
    fun disconnectPreservesJ2kTelemetryUntilSessionReconnectResetsIt() {
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val host = createHost("session_reconnect", dispatcher)
        scheduler.runCurrent()

        // First connect establishes a session; seed telemetry during active session.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()
        seedJ2kTelemetry()
        assertTrue(J2kDecoder.telemetrySnapshot().decodeCount > 0L)
        assertTrue(NativeJ2kDecoder.telemetrySnapshot().decodeCount > 0L)

        // Disconnecting must preserve final decode metrics for post-disconnect bug reports.
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        scheduler.runCurrent()
        assertTrue(J2kDecoder.telemetrySnapshot().decodeCount > 0L)
        assertTrue(NativeJ2kDecoder.telemetrySnapshot().decodeCount > 0L)

        // Reconnecting / relogin resets both J2K decoders cleanly for the new session.
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        scheduler.runCurrent()
        val j2kAfterReconnect = J2kDecoder.telemetrySnapshot()
        assertEquals(0L, j2kAfterReconnect.decodeCount)
        assertNull(j2kAfterReconnect.meanDecodeMs)
        assertNull(j2kAfterReconnect.lastDecodeMs)
        assertNull(j2kAfterReconnect.maxDecodeMs)

        val nativeAfterReconnect = NativeJ2kDecoder.telemetrySnapshot()
        assertEquals(0L, nativeAfterReconnect.decodeCount)
        assertEquals(0L, nativeAfterReconnect.failureCount)
        assertNull(nativeAfterReconnect.meanDecodeMs)
        assertNull(nativeAfterReconnect.lastDecodeMs)
        assertNull(nativeAfterReconnect.maxDecodeMs)
    }
}
