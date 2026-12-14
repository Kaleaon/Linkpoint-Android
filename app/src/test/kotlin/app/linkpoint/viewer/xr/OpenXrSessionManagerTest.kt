package app.linkpoint.viewer.xr

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.resolveApplicationLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class OpenXrSessionManagerTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    @Test
    fun manifestQueriesDeclaresOpenXrServiceAndAllKnownXrPackages() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val queriesNodes = doc.getElementsByTagName("queries")
        assertTrue("AndroidManifest.xml must contain a <queries> block", queriesNodes.length > 0)

        val declaredPackages = mutableSetOf<String>()
        val declaredActions = mutableSetOf<String>()
        for (i in 0 until queriesNodes.length) {
            val children = queriesNodes.item(i).childNodes
            for (j in 0 until children.length) {
                val node = children.item(j)
                when (node.nodeName) {
                    "package" -> {
                        node.attributes?.getNamedItem("android:name")?.nodeValue?.let { declaredPackages += it }
                    }

                    "intent" -> {
                        val intentChildren = node.childNodes
                        for (k in 0 until intentChildren.length) {
                            val child = intentChildren.item(k)
                            if (child.nodeName == "action") {
                                child.attributes?.getNamedItem("android:name")?.nodeValue?.let { declaredActions += it }
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "<queries> must declare org.khronos.openxr.OpenXRRuntimeService intent action",
            "org.khronos.openxr.OpenXRRuntimeService" in declaredActions,
        )
        for (pkg in OpenXrSessionManager.KNOWN_XR_PACKAGES) {
            assertTrue(
                "<queries> must declare <package android:name=\"$pkg\" />",
                pkg in declaredPackages,
            )
        }
    }

    @Test
    fun probeRuntimeReportsNotDetectedWhenNoServiceOrKnownPackageIsInstalled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val manager = OpenXrSessionManager(app)
        assertFalse(manager.status.value.openXrDetected)
        assertEquals("Stereo Side-by-Side", manager.status.value.runtimeName)
    }

    @Test
    fun probeRuntimeFallbackDetectsInstalledAndroidXrPackage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.google.android.xr.runtime"
            },
        )

        val manager = OpenXrSessionManager(app)
        assertTrue(manager.status.value.openXrDetected)
        assertEquals("Android XR OpenXR Runtime", manager.status.value.runtimeName)
    }

    @Test
    fun probeRuntimeFallbackDetectsInstalledMetaXrPackage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.meta.xr.runtime"
            },
        )

        val manager = OpenXrSessionManager(app)
        assertTrue(manager.status.value.openXrDetected)
        assertEquals("Meta OpenXR Runtime", manager.status.value.runtimeName)
    }

    @Test
    fun probeRuntimeFallbackDetectsInstalledMonadoPackage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "org.freedesktop.monado.openxr_runtime"
            },
        )

        val manager = OpenXrSessionManager(app)
        assertTrue(manager.status.value.openXrDetected)
        assertEquals("Monado OpenXR Runtime", manager.status.value.runtimeName)
    }

    @Test
    fun resolveApplicationLabelReturnsInstalledLabelAndNullForMissingPackage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.example.referrer"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.example.referrer"
                    nonLocalizedLabel = "Example Referrer"
                }
            },
        )

        assertEquals("Example Referrer", resolveApplicationLabel(app.packageManager, "com.example.referrer"))
        assertNull(resolveApplicationLabel(app.packageManager, "com.example.missing"))
    }
}
