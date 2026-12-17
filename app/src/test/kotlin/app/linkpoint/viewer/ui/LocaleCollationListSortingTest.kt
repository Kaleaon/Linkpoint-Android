package app.linkpoint.viewer.ui

import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale
import java.util.UUID

/**
 * Multi-locale behavioral collation tests covering all five migrated list controllers:
 * Friends ([filterAndSortFriends]), Groups ([GroupListSortFilter.filterAndSort]),
 * Radar ([RadarFilterSortLogic.filterAndSortAvatars] and [RadarFilterSortLogic.sortObjectsForRadar]),
 * Routines ([buildRoutineOutfitOptions]), and Ledger ([TransactionsLogic.computeTopRecipients]).
 */
class LocaleCollationListSortingTest {

    private data class LocaleCollationCase(
        val tag: String,
        val unsorted: List<String>,
        val expectedAscending: List<String>,
    )

    private val sevenLocaleCases = listOf(
        LocaleCollationCase(
            tag = "de",
            unsorted = listOf("Zebra", "Äpfel", "Alpha"),
            expectedAscending = listOf("Alpha", "Äpfel", "Zebra"),
        ),
        LocaleCollationCase(
            tag = "fr",
            unsorted = listOf("Zèbre", "Éclair", "Café"),
            expectedAscending = listOf("Café", "Éclair", "Zèbre"),
        ),
        LocaleCollationCase(
            tag = "es",
            unsorted = listOf("Zapato", "Árbol", "Casa"),
            expectedAscending = listOf("Árbol", "Casa", "Zapato"),
        ),
        LocaleCollationCase(
            tag = "pt-BR",
            unsorted = listOf("Zebra", "Águia", "Casa"),
            expectedAscending = listOf("Águia", "Casa", "Zebra"),
        ),
        LocaleCollationCase(
            tag = "ru",
            unsorted = listOf("Яна", "Елена", "Ёжик"),
            expectedAscending = listOf("Ёжик", "Елена", "Яна"),
        ),
        LocaleCollationCase(
            tag = "zh-CN",
            unsorted = listOf("深圳", "上海", "北京"),
            expectedAscending = listOf("北京", "上海", "深圳"),
        ),
        LocaleCollationCase(
            tag = "ar",
            unsorted = listOf("زيد", "أمل", "بدر"),
            expectedAscending = listOf("أمل", "بدر", "زيد"),
        ),
    )

    private fun uuidForIndex(index: Int): UUID = UUID.fromString("00000000-0000-0000-0000-%012d".format(Locale.ROOT, index + 1))

    @Test
    fun friendsSortUsesLocaleCollationAcrossSevenLocalesAndPreservesBlankLastAndUuidTieBreak() {
        for (case in sevenLocaleCases) {
            val locale = Locale.forLanguageTag(case.tag)
            val blankId = uuidForIndex(99)
            val friends = case.unsorted.mapIndexed { idx, name ->
                Friend(id = uuidForIndex(idx), name = name, online = true, rightsGiven = 0, rightsHas = 0)
            } + Friend(id = blankId, name = "   ", online = true, rightsGiven = 0, rightsHas = 0)

            val asc = filterAndSortFriends(
                friends = friends,
                activePeopleSubView = "all",
                searchQuery = "",
                sortOrder = FriendSortOrder.NAME_ASC,
                locale = locale,
            )
            assertEquals("Friends NAME_ASC mismatch for ${case.tag}", case.expectedAscending, asc.take(3).map { it.name })
            assertEquals("Blank friend must stay last in NAME_ASC for ${case.tag}", blankId, asc.last().id)

            val desc = filterAndSortFriends(
                friends = friends,
                activePeopleSubView = "all",
                searchQuery = "",
                sortOrder = FriendSortOrder.NAME_DESC,
                locale = locale,
            )
            assertEquals("Friends NAME_DESC mismatch for ${case.tag}", case.expectedAscending.reversed(), desc.take(3).map { it.name })
            assertEquals("Blank friend must stay last in NAME_DESC for ${case.tag}", blankId, desc.last().id)

            val status = filterAndSortFriends(
                friends = friends,
                activePeopleSubView = "all",
                searchQuery = "",
                sortOrder = FriendSortOrder.STATUS,
                locale = locale,
            )
            assertEquals("Friends STATUS mismatch for ${case.tag}", case.expectedAscending, status.take(3).map { it.name })
            assertEquals("Blank friend must stay last in STATUS for ${case.tag}", blankId, status.last().id)
        }

        // Tie-break by UUID when names compare equal under Collator.SECONDARY
        val idLow = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val idHigh = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val tied = filterAndSortFriends(
            friends = listOf(
                Friend(id = idHigh, name = "alice", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = idLow, name = "Alice", online = true, rightsGiven = 0, rightsHas = 0),
            ),
            activePeopleSubView = "all",
            searchQuery = "",
            sortOrder = FriendSortOrder.NAME_ASC,
            locale = Locale.GERMANY,
        )
        assertEquals(listOf(idLow, idHigh), tied.map { it.id })
    }

    @Test
    fun groupsSortUsesLocaleCollationAcrossSevenLocalesAndPreservesUuidTieBreak() {
        for (case in sevenLocaleCases) {
            val locale = Locale.forLanguageTag(case.tag)
            val groups = case.unsorted.mapIndexed { idx, name ->
                GroupInfo(id = uuidForIndex(idx), name = name, acceptNotices = true)
            }

            val sorted = GroupListSortFilter.filterAndSort(
                groups = groups,
                sortMode = GroupListSortMode.ALPHABETICAL,
                locale = locale,
            )
            assertEquals("Groups ALPHABETICAL mismatch for ${case.tag}", case.expectedAscending, sorted.map { it.name })
        }

        // Tie-break by UUID when group names compare equal under Collator.SECONDARY
        val idLow = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val idHigh = UUID.fromString("00000000-0000-0000-0000-000000000002")
        val tied = GroupListSortFilter.filterAndSort(
            groups = listOf(
                GroupInfo(id = idHigh, name = "builders", acceptNotices = true),
                GroupInfo(id = idLow, name = "Builders", acceptNotices = true),
            ),
            sortMode = GroupListSortMode.ALPHABETICAL,
            locale = Locale.GERMANY,
        )
        assertEquals(listOf(idLow, idHigh), tied.map { it.id })
    }

    @Test
    fun radarAvatarsAndObjectsSortUseLocaleCollationAcrossSevenLocalesWithBlankLast() {
        for (case in sevenLocaleCases) {
            val locale = Locale.forLanguageTag(case.tag)
            val blankAvatarId = uuidForIndex(99)
            val avatars = case.unsorted.mapIndexed { idx, name ->
                NearbyAvatar(id = uuidForIndex(idx), name = " $name ", x = 128, y = 128, z = 25, distance = 10.0)
            } + NearbyAvatar(id = blankAvatarId, name = "   ", x = 128, y = 128, z = 25, distance = 5.0)

            val sortedAvatars = RadarFilterSortLogic.filterAndSortAvatars(
                avatars = avatars,
                query = "",
                filter = RadarAvatarFilter.ALL,
                sort = RadarAvatarSort.NAME,
                friendIds = emptySet(),
                selfX = 128f,
                selfY = 128f,
                selfZ = 25f,
                hideNames = false,
                hideLocation = false,
                locale = locale,
            )
            assertEquals(
                "Radar avatars NAME mismatch for ${case.tag}",
                case.expectedAscending,
                sortedAvatars.take(3).map { it.name?.trim() },
            )
            assertEquals("Blank avatar must stay last for ${case.tag}", blankAvatarId, sortedAvatars.last().id)

            val objects = case.unsorted.mapIndexed { idx, name ->
                AreaSearchItem(
                    localId = (idx + 1).toLong(),
                    fullId = uuidForIndex(idx),
                    name = name,
                    hoverText = null,
                    ownerName = null,
                    isAvatar = false,
                    isAttachment = false,
                    isScripted = false,
                    isLight = false,
                    distanceMeters = 12f,
                    worldPos = Vec3(128f, 128f, 25f),
                )
            } + AreaSearchItem(
                localId = 999L,
                fullId = uuidForIndex(99),
                name = "",
                hoverText = null,
                ownerName = null,
                isAvatar = false,
                isAttachment = false,
                isScripted = false,
                isLight = false,
                distanceMeters = 2f,
                worldPos = Vec3(128f, 128f, 25f),
            )

            val sortedObjects = RadarFilterSortLogic.sortObjectsForRadar(
                items = objects,
                sort = RadarObjectSort.NAME,
                selfZ = 25f,
                hideLocation = false,
                locale = locale,
            )
            assertEquals(
                "Radar objects NAME mismatch for ${case.tag}",
                case.expectedAscending,
                sortedObjects.take(3).map { it.name },
            )
            assertEquals("Blank object must stay last for ${case.tag}", 999L, sortedObjects.last().localId)
        }
    }

    @Test
    fun routinesOutfitsSortUsesLocaleCollationAcrossSevenLocales() {
        val myOutfitsId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000000")
        for (case in sevenLocaleCases) {
            val locale = Locale.forLanguageTag(case.tag)
            val folders = buildMap {
                put(myOutfitsId, InventoryFolder(id = myOutfitsId, parentId = null, name = "My Outfits", typeDefault = 48, version = 1))
                case.unsorted.forEachIndexed { idx, name ->
                    val id = uuidForIndex(idx)
                    put(id, InventoryFolder(id = id, parentId = myOutfitsId, name = name, typeDefault = 47, version = 1))
                }
            }
            val inventory = InventoryState(folders = folders, rootId = myOutfitsId)

            val options = buildRoutineOutfitOptions(
                inventory = inventory,
                myOutfitsId = myOutfitsId,
                locale = locale,
            )
            assertEquals(
                "Routines outfits mismatch for ${case.tag}",
                case.expectedAscending,
                options.map { it.name },
            )
        }
    }

    @Test
    fun ledgerTopRecipientsBreaksOutflowTiesWithLocaleCollationAcrossSevenLocales() {
        for (case in sevenLocaleCases) {
            val locale = Locale.forLanguageTag(case.tag)
            val notices = case.unsorted.mapIndexed { idx, name ->
                PaymentNotice(
                    id = (idx + 1).toLong(),
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = uuidForIndex(idx),
                    targetName = name,
                    isResident = true,
                    amount = 100,
                    timestampMs = 1_700_000_000_000L + idx,
                )
            }

            val top = TransactionsLogic.computeTopRecipients(
                notices = notices,
                limit = 5,
                locale = locale,
            )
            assertEquals(
                "Ledger top recipients tie-break mismatch for ${case.tag}",
                case.expectedAscending,
                top.map { it.name },
            )
        }
    }

    @Test
    fun dynamicDefaultLocaleSwitchesReSortImmediatelyWithoutRestart() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("de"))
            val deGroups = GroupListSortFilter.filterAndSort(
                groups = listOf(
                    GroupInfo(id = uuidForIndex(0), name = "Zebra", acceptNotices = true),
                    GroupInfo(id = uuidForIndex(1), name = "Äpfel", acceptNotices = true),
                ),
                sortMode = GroupListSortMode.ALPHABETICAL,
            )
            assertEquals(listOf("Äpfel", "Zebra"), deGroups.map { it.name })

            Locale.setDefault(Locale.forLanguageTag("ru"))
            val ruFriends = filterAndSortFriends(
                friends = listOf(
                    Friend(id = uuidForIndex(0), name = "Яна", online = true, rightsGiven = 0, rightsHas = 0),
                    Friend(id = uuidForIndex(1), name = "Ёжик", online = true, rightsGiven = 0, rightsHas = 0),
                ),
                activePeopleSubView = "all",
                searchQuery = "",
                sortOrder = FriendSortOrder.NAME_ASC,
            )
            assertEquals(listOf("Ёжик", "Яна"), ruFriends.map { it.name })
        } finally {
            Locale.setDefault(previous)
        }
    }
}
