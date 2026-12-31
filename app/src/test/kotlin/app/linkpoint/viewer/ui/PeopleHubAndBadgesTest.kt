package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.ui.components.formatBadgeCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Unit and source-contract tests for unified PeopleHubScreen, LinkpointBadge,
 * outgoing IM thread title resolution, compact FriendsScreen rows, and 17-shell badge wiring.
 */
class PeopleHubAndBadgesTest {

    private fun uiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer"),
            File("app/src/main/kotlin/app/linkpoint/viewer"),
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun formatBadgeCountCapsAt99PlusAndHidesNonPositive() {
        assertNull(formatBadgeCount(-3))
        assertNull(formatBadgeCount(0))
        assertEquals("1", formatBadgeCount(1))
        assertEquals("42", formatBadgeCount(42))
        assertEquals("99", formatBadgeCount(99))
        assertEquals("99+", formatBadgeCount(100))
        assertEquals("99+", formatBadgeCount(512))
    }

    @Test
    fun resolveImThreadTitleUsesRecipientPeerNameInsteadOfSelfName() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val outgoingOnly = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = selfId,
                fromName = "Test Resident",
                text = "Hey, are you online?",
                sessionId = peerId,
                outgoing = true,
                timestampMs = 1000L,
                peerName = "Elena Vance",
            ),
        )
        val resolved = resolveImThreadTitle(
            threadEntries = outgoingOnly,
            otherId = peerId,
            knownNames = emptyMap(),
            friends = emptyList(),
        )
        assertEquals("Elena Vance", resolved)
    }

    @Test
    fun resolveImThreadTitleFallsBackToFriendsAndKnownNames() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val outgoingNoPeerName = listOf(
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = selfId,
                fromName = "Test Resident",
                text = "Ping",
                sessionId = peerId,
                outgoing = true,
                timestampMs = 1000L,
                peerName = null,
            ),
        )
        assertEquals(
            "Marcus Sterling",
            resolveImThreadTitle(
                threadEntries = outgoingNoPeerName,
                otherId = peerId,
                knownNames = emptyMap(),
                friends = listOf(Friend(id = peerId, name = "Marcus Sterling", online = true, rightsGiven = 0, rightsHas = 0)),
            ),
        )
        assertEquals(
            "Maya Lin",
            resolveImThreadTitle(
                threadEntries = outgoingNoPeerName,
                otherId = peerId,
                knownNames = mapOf(peerId to "Maya Lin"),
                friends = emptyList(),
            ),
        )
    }

    @Test
    fun navigationEnumsRemoveRadarAndDuplicateMoreDestinations() {
        assertEquals(
            listOf("CHAT", "PEOPLE", "MAP", "WORLD", "MORE"),
            NavDestination.entries.map { it.toTelemetryTabName() }.distinct(),
        )
        assertEquals(listOf("FRIENDS", "NEARBY", "GROUPS", "RECENT", "CONTACTS"), PeopleHubTab.entries.map { it.name })
        assertTrue(SplitCockpitPane.entries.any { it.name == "PEOPLE" })
        assertFalse(SplitCockpitPane.entries.any { it.name == "RADAR" })
        val moreSrc = File(uiDir(), "ui/MoreScreens.kt").readText()
        assertTrue("MoreScreen.GROUPS" in moreSrc)
        assertFalse("MoreScreen.CONTACTS" in moreSrc)
    }

    @Test
    fun linkpointBadgeUsesThemeTokensWithZeroHardcodedHexColors() {
        val badgeFile = listOf(
            File("viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointBadge.kt"),
            File("../viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/LinkpointBadge.kt"),
        ).first { it.isFile }
        val badgeSrc = badgeFile.readText()
        assertTrue("LocalLinkpoint.current" in badgeSrc)
        assertTrue("LocalLinkpointLook.current" in badgeSrc)
        assertTrue("LocalHighContrastEnabled.current" in badgeSrc)
        assertTrue("ThemedSurfaceRole.BADGE" in badgeSrc)
        assertTrue("scaledAvatarSize(" in badgeSrc)
        assertTrue(".badge" in badgeSrc)
        assertTrue(".onBadge" in badgeSrc)
        assertTrue("look.badgeShape" in badgeSrc)
        assertFalse("LinkpointBadge must not hardcode hex colors", "Color(0x" in badgeSrc)
    }

    @Test
    fun allShellFilesWireDestinationBadgesAndBadgeComponents() {
        val rootSrc = listOf(
            "ui/Root.kt",
            "ui/RootMainEffects.kt",
            "ui/RootMainActiveContent.kt",
            "ui/RootMainShellHost.kt",
            "ui/RootNavigationEffects.kt",
            "ui/RootModalAndOverlayHosts.kt",
            "ui/RootDestinationRouting.kt",
            "ui/RootNavChromeShells.kt",
            "ui/RootNavMetroAndRuleShells.kt",
            "ui/RootNavEditorialAndDockShells.kt",
            "ui/CompactDockShell.kt",
            "ui/RootLcarsShell.kt",
            "ui/RootOrbitalShell.kt",
        ).joinToString("\n") { File(uiDir(), it).readText() }
        val designPacksSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        val classicSrc = listOf(
            "ui/ClassicWinampShell.kt",
            "ui/ClassicWin95Shell.kt",
            "ui/ClassicFrutigerAeroShell.kt",
            "ui/ClassicPspXmbShell.kt",
            "ui/ClassicMacAquaShell.kt",
        ).joinToString("\n") { File(uiDir(), it).readText() }
        val canonicalSrc = File(uiDir(), "ui/CanonicalPackShells.kt").readText()

        assertTrue("destinationBadges = destinationBadges" in rootSrc)
        assertTrue("PeopleHubScreen(host)" in rootSrc)
        assertTrue("ShellBadgedTabIcon" in rootSrc)
        val shellChromeSrc = listOf(
            "ui/ShellChromePrimitives.kt",
            "ui/ShellTabLabelsAndBadges.kt",
            "ui/ShellMetroCompactChrome.kt",
        ).joinToString("\n") { KotlinPackageSourceLookup.readAppSource("app/linkpoint/viewer/$it") }
        assertTrue("fun ShellBadgedTabIcon" in shellChromeSrc)
        assertTrue("LinkpointBadge(" in shellChromeSrc)
        assertTrue("state.badgeCount(dest)" in designPacksSrc)
        assertTrue("ShellBadgedTabIcon" in designPacksSrc)
        assertTrue("state.badgeCount(dest)" in classicSrc)
        assertTrue("ShellBadgedTabIcon" in classicSrc)
        assertTrue("state.badgeCount(dest)" in canonicalSrc)
        assertFalse("LocalTabBadges" in rootSrc)
        assertFalse("LocalTabBadges" in designPacksSrc)
        assertFalse("LocalTabBadges" in classicSrc)
        assertFalse("LocalTabBadges" in canonicalSrc)
    }

    @Test
    fun legacyRadarDebugTabMapsToPeopleHubNearby() {
        val mainActivitySrc = File(uiDir(), "MainActivity.kt").readText()
        val rootSrc = listOf(
            "ui/Root.kt",
            "ui/RootMainEffects.kt",
            "ui/RootMainActiveContent.kt",
            "ui/RootMainShellHost.kt",
            "ui/RootNavigationEffects.kt",
            "ui/RootDestinationRouting.kt",
        ).joinToString("\n") { File(uiDir(), it).readText() }
        assertTrue("PeopleHubTab.NEARBY" in mainActivitySrc)
        assertTrue("PeopleHubTab.NEARBY" in rootSrc)
    }

    @Test
    fun nearbyWithIdentityDropsNilResidentsAndKeepsPartialZero() {
        val nil = UUID.fromString("00000000-0000-0000-0000-000000000000")
        val partialZero = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val real = UUID.randomUUID()
        fun avatar(id: UUID) = NearbyAvatar(id = id, name = null, x = 1, y = 2, z = 3, distance = 4.0)
        val filtered = nearbyWithIdentity(listOf(avatar(nil), avatar(partialZero), avatar(nil), avatar(real)))
        assertEquals(listOf(partialZero, real), filtered.map { it.id })
        assertTrue(nearbyWithIdentity(emptyList()).isEmpty())
    }

    @Test
    fun friendAndContactActionsOmitNullAgentButKeepNonzeroIds() {
        val nil = UUID(0L, 0L)
        val resident = UUID(0L, 1L)
        assertNull(personIdTestTag("friend_more", nil))
        assertNull(contactIdTestTag("contact_im", nil.toString()))
        assertEquals("friend_more_$resident", personIdTestTag("friend_more", resident))
        assertEquals("contact_im_$resident", contactIdTestTag("contact_im", resident.toString()))
    }

    @Test
    fun compactFriendsRowUsesOverflowSheetAndContactsHasImButton() {
        val peopleSrc = listOf(
            "PeopleScreens.kt",
            "PeopleFriendsTab.kt",
            "PeopleRadarTab.kt",
            "PeopleRadarPlotCanvas.kt",
            "PeopleRadarListSections.kt",
        ).joinToString("\n") { File(uiDir(), "ui/$it").readText() }
        val moreSrc = File(uiDir(), "ui/ContactsScreen.kt").readText()
        assertTrue("ThemedBottomSheet" in peopleSrc)
        assertTrue("testTagForPersonId(\"friend_more\"" in peopleSrc)
        assertTrue("people_hub_tab_" in peopleSrc)
        assertTrue("testTagForContactId(\"contact_im\"" in moreSrc)
    }
}
