package app.linkpoint.viewer.host

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class AppViewerHostResourcesExhaustivenessTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun allViewerHostStringKeysResolveToNonZeroResourceIds() {
        assertTrue("ViewerHostStringKey.entries must not be empty", ViewerHostStringKey.entries.isNotEmpty())
        val unmapped = mutableListOf<ViewerHostStringKey>()
        for (key in ViewerHostStringKey.entries) {
            val resId = AppViewerHostResources.resolveStringRes(key)
            if (resId == 0) {
                unmapped += key
            }
        }
        assertTrue(
            "Every ViewerHostStringKey must resolve to a non-zero resource ID; unmapped=$unmapped",
            unmapped.isEmpty(),
        )
    }

    @Test
    fun allViewerHostPluralKeysResolveToNonZeroResourceIds() {
        assertTrue("ViewerHostPluralKey.entries must not be empty", ViewerHostPluralKey.entries.isNotEmpty())
        for (key in ViewerHostPluralKey.entries) {
            val resId = AppViewerHostResources.resolvePluralRes(key)
            assertNotEquals("ViewerHostPluralKey.$key must resolve to a non-zero resource ID", 0, resId)
        }
    }

    @Test
    fun allViewerHostDrawableKeysResolveToNonZeroResourceIds() {
        assertTrue("ViewerHostDrawableKey.entries must not be empty", ViewerHostDrawableKey.entries.isNotEmpty())
        for (key in ViewerHostDrawableKey.entries) {
            val resId = AppViewerHostResources.resolveDrawableRes(key)
            assertNotEquals("ViewerHostDrawableKey.$key must resolve to a non-zero resource ID", 0, resId)
        }
    }

    @Test
    fun allViewerHostMipmapKeysResolveToNonZeroResourceIds() {
        assertTrue("ViewerHostMipmapKey.entries must not be empty", ViewerHostMipmapKey.entries.isNotEmpty())
        for (key in ViewerHostMipmapKey.entries) {
            val resId = AppViewerHostResources.resolveMipmapRes(key)
            assertNotEquals("ViewerHostMipmapKey.$key must resolve to a non-zero resource ID", 0, resId)
        }
    }
}
