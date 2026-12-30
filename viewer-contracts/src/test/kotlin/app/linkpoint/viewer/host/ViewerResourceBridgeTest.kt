package app.linkpoint.viewer.host

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class ViewerResourceBridgeTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(10)

    @Before
    fun setUp() {
        ViewerResourceBridge.clearNamedProvidersForTest()
    }

    @After
    fun tearDown() {
        ViewerResourceBridge.clearNamedProvidersForTest()
    }

    @Test
    fun uninstalledNamedProvidersReturnDeterministicNonZeroSyntheticIds() {
        val stringIdFirst = ViewerResourceBridge.stringResByName("test_uninstalled_string_a", "Fallback A")
        val stringIdRepeat = ViewerResourceBridge.stringResByName("test_uninstalled_string_a", "Fallback A")
        val stringIdOther = ViewerResourceBridge.stringResByName("test_uninstalled_string_b", "Fallback B")
        assertTrue("Synthetic string ID must be non-zero", stringIdFirst != 0)
        assertEquals("Synthetic string ID must be deterministic", stringIdFirst, stringIdRepeat)
        assertNotEquals("Distinct string keys must produce distinct synthetic IDs", stringIdFirst, stringIdOther)
        assertTrue("Synthetic string ID should be in expected base range", stringIdFirst in 0x7F9E0000..0x7F9EFFFF)

        val pluralIdFirst = ViewerResourceBridge.pluralResByName("test_uninstalled_plural_a", "1 item", "%d items")
        val pluralIdRepeat = ViewerResourceBridge.pluralResByName("test_uninstalled_plural_a", "1 item", "%d items")
        val pluralIdOther = ViewerResourceBridge.pluralResByName("test_uninstalled_plural_b", "1 item", "%d items")
        assertTrue("Synthetic plural ID must be non-zero", pluralIdFirst != 0)
        assertEquals("Synthetic plural ID must be deterministic", pluralIdFirst, pluralIdRepeat)
        assertNotEquals("Distinct plural keys must produce distinct synthetic IDs", pluralIdFirst, pluralIdOther)
        assertTrue("Synthetic plural ID should be in expected base range", pluralIdFirst in 0x7F9F0000..0x7F9FFFFF)

        val drawableIdFirst = ViewerResourceBridge.drawableResByName("test_uninstalled_drawable_a")
        val drawableIdRepeat = ViewerResourceBridge.drawableResByName("test_uninstalled_drawable_a")
        val drawableIdOther = ViewerResourceBridge.drawableResByName("test_uninstalled_drawable_b")
        assertTrue("Synthetic drawable ID must be non-zero", drawableIdFirst != 0)
        assertEquals("Synthetic drawable ID must be deterministic", drawableIdFirst, drawableIdRepeat)
        assertNotEquals("Distinct drawable keys must produce distinct synthetic IDs", drawableIdFirst, drawableIdOther)
        assertTrue("Synthetic drawable ID should be in expected base range", drawableIdFirst in 0x7FA00000..0x7FA0FFFF)

        val mipmapIdFirst = ViewerResourceBridge.mipmapResByName("test_uninstalled_mipmap_a")
        val mipmapIdRepeat = ViewerResourceBridge.mipmapResByName("test_uninstalled_mipmap_a")
        val mipmapIdOther = ViewerResourceBridge.mipmapResByName("test_uninstalled_mipmap_b")
        assertTrue("Synthetic mipmap ID must be non-zero", mipmapIdFirst != 0)
        assertEquals("Synthetic mipmap ID must be deterministic", mipmapIdFirst, mipmapIdRepeat)
        assertNotEquals("Distinct mipmap keys must produce distinct synthetic IDs", mipmapIdFirst, mipmapIdOther)
        assertTrue("Synthetic mipmap ID should be in expected base range", mipmapIdFirst in 0x7FA10000..0x7FA1FFFF)
    }

    @Test
    fun installedNamedProvidersReturnProviderIdOnHitAndZeroOnMiss() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name -> if (name == "known_string") 0x7F120001 else 0 },
            pluralProvider = { name -> if (name == "known_plural") 0x7F110002 else 0 },
            drawableProvider = { name -> if (name == "known_drawable") 0x7F080003 else 0 },
            mipmapProvider = { name -> if (name == "known_mipmap") 0x7F0E0004 else 0 },
        )

        assertEquals(0x7F120001, ViewerResourceBridge.stringResByName("known_string", "Fallback"))
        assertEquals(0, ViewerResourceBridge.stringResByName("missing_string", "Fallback"))

        assertEquals(0x7F110002, ViewerResourceBridge.pluralResByName("known_plural", "One", "Other"))
        assertEquals(0, ViewerResourceBridge.pluralResByName("missing_plural", "One", "Other"))

        assertEquals(0x7F080003, ViewerResourceBridge.drawableResByName("known_drawable"))
        assertEquals(0, ViewerResourceBridge.drawableResByName("missing_drawable"))

        assertEquals(0x7F0E0004, ViewerResourceBridge.mipmapResByName("known_mipmap"))
        assertEquals(0, ViewerResourceBridge.mipmapResByName("missing_mipmap"))
    }
}
