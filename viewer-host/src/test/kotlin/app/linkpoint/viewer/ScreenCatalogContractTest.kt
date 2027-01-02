package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-Kotlin JVM contract test enforcing parity between Android's [ScreenSubViewRegistry]
 * (`CSUB` and `LIVE_SHELL_SCREENS`) and `linkpoint-design/docs/screen-catalog.json`.
 */
class ScreenCatalogContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun teleportScreenIsRegisteredAsLiveShellConsumer() {
        assertTrue(
            "SCREEN_TELEPORT must be in LIVE_SHELL_SCREENS",
            ScreenSubViewRegistry.SCREEN_TELEPORT in ScreenSubViewRegistry.LIVE_SHELL_SCREENS,
        )
        assertTrue(
            "hasLiveShellConsumer(SCREEN_TELEPORT) must be true",
            ScreenSubViewRegistry.hasLiveShellConsumer(ScreenSubViewRegistry.SCREEN_TELEPORT),
        )
        assertEquals(
            listOf("landmark", "history"),
            ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_TELEPORT].orEmpty().map { it.id },
        )
    }

    @Test
    fun csubDefinitionsMatchCatalogContract() {
        val expected = mapOf(
            ScreenSubViewRegistry.SCREEN_PEOPLE to listOf("all", "online", "offline"),
            ScreenSubViewRegistry.SCREEN_INVENTORY to listOf("all", "recent", "worn", "inbox", "marketplace", "library"),
            ScreenSubViewRegistry.SCREEN_GROUPS to listOf("groups", "titles", "roles", "notices"),
            ScreenSubViewRegistry.SCREEN_OUTFITS to listOf("outfits", "saved", "favorites", "starters", "appearance"),
            ScreenSubViewRegistry.SCREEN_PARCEL to listOf("general", "media", "permissions", "objects", "access", "terraform", "estate", "experiences", "environment"),
            ScreenSubViewRegistry.SCREEN_TRANSACTIONS to listOf("all", "payments", "receipts"),
            ScreenSubViewRegistry.SCREEN_MUTE_LIST to listOf("all", "residents", "objects", "sounds"),
            ScreenSubViewRegistry.SCREEN_SEARCH to listOf("web", "destinations", "places", "land_sales", "events", "groups", "people", "classifieds"),
            ScreenSubViewRegistry.SCREEN_TELEPORT to listOf("landmark", "history"),
            ScreenSubViewRegistry.SCREEN_CALENDAR to listOf("events", "watchdog"),
            ScreenSubViewRegistry.SCREEN_GESTURES to listOf("list", "editor"),
        )
        for ((screenKey, expectedIds) in expected) {
            val actualIds = ScreenSubViewRegistry.CSUB[screenKey].orEmpty().map { it.id }
            assertEquals("CSUB drift for $screenKey", expectedIds, actualIds)
        }
    }

    @Test
    fun registrySelectsAndResetsSynchronizedSubViews() {
        val registry = ScreenSubViewRegistry()
        registry.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "offline")
        assertEquals("offline", registry.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))

        registry.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")
        assertEquals("sounds", registry.activeSubView(ScreenSubViewRegistry.SCREEN_MUTE_LIST))

        registry.select(ScreenSubViewRegistry.SCREEN_SEARCH, "classifieds")
        assertEquals("classifieds", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SEARCH))

        registry.select(ScreenSubViewRegistry.SCREEN_CALENDAR, "watchdog")
        assertEquals("watchdog", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))

        registry.select(ScreenSubViewRegistry.SCREEN_TELEPORT, "history")
        assertEquals("history", registry.activeSubView(ScreenSubViewRegistry.SCREEN_TELEPORT))

        registry.select(ScreenSubViewRegistry.SCREEN_GESTURES, "editor")
        assertEquals("editor", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))

        registry.reset()
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_PEOPLE))
        assertEquals("all", registry.activeSubView(ScreenSubViewRegistry.SCREEN_MUTE_LIST))
        assertEquals("places", registry.activeSubView(ScreenSubViewRegistry.SCREEN_SEARCH))
        assertEquals("events", registry.activeSubView(ScreenSubViewRegistry.SCREEN_CALENDAR))
        assertEquals("landmark", registry.activeSubView(ScreenSubViewRegistry.SCREEN_TELEPORT))
        assertEquals("list", registry.activeSubView(ScreenSubViewRegistry.SCREEN_GESTURES))
    }
}
