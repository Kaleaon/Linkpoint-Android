package app.linkpoint.viewer

import android.app.Application

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.util.ReflectionHelpers
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
class AndroidPlatformCompatTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun getApplicationInfoCompatReturnsInfoForInstalledPackageAndThrowsForMissing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.example.installed"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.example.installed"
                    nonLocalizedLabel = "Installed App"
                }
            },
        )

        val installed = app.packageManager.getApplicationInfoCompat("com.example.installed")
        assertEquals("com.example.installed", installed.packageName)
        assertEquals("Installed App", installed.nonLocalizedLabel?.toString())

        try {
            val _ = app.packageManager.getApplicationInfoCompat("com.example.missing")
            fail("Expected PackageManager.NameNotFoundException for missing package")
        } catch (_: PackageManager.NameNotFoundException) {
            // Expected
        }
    }

    @Test
    fun resolveContentProviderCompatReturnsProviderInfoForRegisteredAuthorityAndNullForUnknown() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val registeredAuthority = "com.example.external.provider"
        val externalProvider = ProviderInfo().apply {
            authority = registeredAuthority
            packageName = "com.example.external"
            name = "com.example.external.ExternalProvider"
        }
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.example.external"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.example.external"
                }
                providers = arrayOf(externalProvider)
            },
        )

        withApi33ResolveContentProviderShim(app.packageManager) {
            val resolved = app.packageManager.resolveContentProviderCompat(registeredAuthority)
            assertNotNull(resolved)
            assertEquals("com.example.external", resolved?.packageName)
            assertEquals(registeredAuthority, resolved?.authority)
            assertNull(app.packageManager.resolveContentProviderCompat("com.example.unknown.provider"))
        }
    }

    @Test
    fun isAllowedExternalContentUriRejectsOwnPackageAndAllowsExternalAuthorities() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val ownCustomAuthority = "org.custom.alias.provider"
        val externalAuthority = "com.example.gallery.provider"

        val ownProvider = ProviderInfo().apply {
            authority = ownCustomAuthority
            packageName = app.packageName
            name = "${app.packageName}.AliasProvider"
        }
        val ownPackageInfo = app.packageManager.getPackageInfoCompat(app.packageName)
            ?: PackageInfo().apply {
                packageName = app.packageName
                applicationInfo = ApplicationInfo().apply {
                    packageName = app.packageName
                }
            }
        ownPackageInfo.providers = (ownPackageInfo.providers?.toList().orEmpty() + ownProvider).toTypedArray()
        shadowPm.installPackage(ownPackageInfo)

        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = "com.example.gallery"
                applicationInfo = ApplicationInfo().apply {
                    packageName = "com.example.gallery"
                }
                providers = arrayOf(
                    ProviderInfo().apply {
                        authority = externalAuthority
                        packageName = "com.example.gallery"
                        name = "com.example.gallery.GalleryProvider"
                    },
                )
            },
        )

        withApi33ResolveContentProviderShim(app.packageManager) {
            assertFalse(
                InboundShareStager.isAllowedExternalContentUri(
                    app,
                    Uri.parse("content://${app.packageName}.fileprovider/cache/photo.jpg"),
                ),
            )
            assertFalse(
                InboundShareStager.isAllowedExternalContentUri(
                    app,
                    Uri.parse("content://$ownCustomAuthority/private/photo.jpg"),
                ),
            )
            assertTrue(
                InboundShareStager.isAllowedExternalContentUri(
                    app,
                    Uri.parse("content://$externalAuthority/media/42"),
                ),
            )
            assertTrue(
                InboundShareStager.isAllowedExternalContentUri(
                    app,
                    Uri.parse("content://com.example.unregistered.provider/media/99"),
                ),
            )
        }
    }

    /**
     * Robolectric's ShadowApplicationPackageManager does not yet intercept the API 33
     * `resolveContentProvider(String, ComponentInfoFlags)` overload, which falls through to
     * `IPackageManager.resolveContentProvider(String, long, int)` and throws
     * `UnsupportedOperationException`. Bridge that single binder call back to the shadowed
     * `resolveContentProvider(String, int)` implementation for the duration of the test block.
     */
    private inline fun withApi33ResolveContentProviderShim(
        packageManager: PackageManager,
        block: () -> Unit,
    ) {
        val originalPm = ReflectionHelpers.getField<Any>(packageManager, "mPM")
        val proxy = Proxy.newProxyInstance(
            originalPm.javaClass.classLoader,
            originalPm.javaClass.interfaces,
        ) { _, method, args ->
            if (method.name == "resolveContentProvider" && args != null && args.size >= 2) {
                val authority = args[0] as String
                val flags = (args[1] as Number).toInt()
                @Suppress("DEPRECATION")
                packageManager.resolveContentProvider(authority, flags)
            } else {
                method.invoke(originalPm, *(args ?: emptyArray()))
            }
        }
        ReflectionHelpers.setField(packageManager, "mPM", proxy)
        try {
            block()
        } finally {
            ReflectionHelpers.setField(packageManager, "mPM", originalPm)
        }
    }
}
