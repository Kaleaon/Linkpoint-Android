package app.linkpoint.viewer.data

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class ShoppingWishlistStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val accountAgniA = "secondlife_agni_${"1".repeat(64)}"
    private val accountAgniB = "secondlife_agni_${"2".repeat(64)}"
    private val accountOsgridA = "osgrid_org_${"3".repeat(64)}"

    @Test
    fun `store persists and reloads items scoped by account and grid`() {
        val dir = tempFolder.newFolder("wishlists")
        val store = ShoppingWishlistStore(dir)

        val (snap1, hair) = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            x = 128,
            y = 144,
            z = 25,
            gridScope = "secondlife_agni",
            category = "Hair",
            vendorObjectId = "00000000-0000-0000-0000-000000000001",
            nowMs = 1_000L,
        )
        val snap2 = ShoppingWishlistReducer.setDecision(snap1, hair.id, WishlistDecision.BUY, nowMs = 2_000L)
        val snap3 = ShoppingWishlistReducer.linkDemo(
            snapshot = snap2,
            itemId = hair.id,
            demoId = "00000000-0000-0000-0000-0000000000aa",
            isFolder = true,
            demoName = "Velvet Wave Hair [DEMO]",
            nowMs = 3_000L,
        )
        store.save(accountAgniA, snap3)

        val reloadedStore = ShoppingWishlistStore(dir)
        val loadedA = reloadedStore.load(accountAgniA)
        assertEquals(1, loadedA.items.size)
        val item = loadedA.items.single()
        assertEquals("Velvet Wave Hair", item.title)
        assertEquals("Aurelia Hair", item.creatorName)
        assertEquals(350, item.priceLinden)
        assertEquals("secondlife://Fameshed/128/144/25", item.storeSlurl)
        assertEquals("Hair", item.category)
        assertEquals(WishlistDecision.BUY, item.decision)
        assertEquals("00000000-0000-0000-0000-0000000000aa", item.linkedDemoId)
        assertTrue(item.linkedDemoIsFolder)
        assertEquals("Velvet Wave Hair [DEMO]", item.linkedDemoName)

        // Isolated from other accounts and grids
        assertTrue(reloadedStore.load(accountAgniB).items.isEmpty())
        assertTrue(reloadedStore.load(accountOsgridA).items.isEmpty())
    }

    @Test
    fun `clearAccount and clearGrid remove only matching scoped storage`() {
        val dir = tempFolder.newFolder("wishlists_clear")
        val store = ShoppingWishlistStore(dir)

        val sampleA = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Combat Lace Boots",
            creatorName = "Nyx Studio",
            priceLinden = 300,
            storeSlurl = "secondlife://Uber/84/210/25",
            regionName = "Uber",
            nowMs = 1_000L,
        ).first
        store.save(accountAgniA, sampleA)
        store.save(accountAgniB, sampleA)
        store.save(accountOsgridA, sampleA)

        // Blank grid key must be rejected safely
        store.clearGrid("   ")
        assertEquals(1, store.load(accountAgniA).items.size)

        // Clear single account
        store.clearAccount(accountAgniA)
        assertTrue(store.load(accountAgniA).items.isEmpty())
        assertEquals(1, store.load(accountAgniB).items.size)
        assertEquals(1, store.load(accountOsgridA).items.size)

        // Clear entire Agni grid
        store.clearGrid("secondlife_agni")
        assertTrue(store.load(accountAgniB).items.isEmpty())
        assertEquals(1, store.load(accountOsgridA).items.size)
        assertFalse(File(dir, "secondlife_agni").exists())
    }

    @Test
    fun `pinOrUpdateItem deduplicates by vendorObjectId and preserves decision and demo link`() {
        val (snap1, first) = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            vendorObjectId = "vendor-1",
            nowMs = 100L,
        )
        val snap2 = ShoppingWishlistReducer.setDecision(snap1, first.id, WishlistDecision.BUY, nowMs = 150L)
        val snap3 = ShoppingWishlistReducer.linkDemo(snap2, first.id, "demo-folder-1", true, "Hair DEMO", nowMs = 175L)

        val (snap4, updated) = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = snap3,
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 325,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            vendorObjectId = "vendor-1",
            nowMs = 200L,
        )

        assertEquals(1, snap4.items.size)
        assertEquals(first.id, updated.id)
        assertEquals(325, updated.priceLinden)
        assertEquals(WishlistDecision.BUY, updated.decision)
        assertEquals("demo-folder-1", updated.linkedDemoId)
    }

    @Test
    fun `budget rollup sums BUY items with today outflow against daily cap and hard block mode`() {
        val nowMs = Instant.parse("2026-12-28T15:00:00Z").toEpochMilli()
        val yesterdayMs = Instant.parse("2026-12-27T15:00:00Z").toEpochMilli()

        val items = listOf(
            ShoppingWishlistItem(
                id = "1",
                title = "Velvet Wave Hair",
                priceLinden = 350,
                category = "Hair",
                decision = WishlistDecision.BUY,
            ),
            ShoppingWishlistItem(
                id = "2",
                title = "Solstice Bob Hair",
                priceLinden = 420,
                category = "Hair",
                decision = WishlistDecision.SKIPPED,
            ),
            ShoppingWishlistItem(
                id = "3",
                title = "Combat Lace Boots",
                priceLinden = 300,
                category = "Boots",
                decision = WishlistDecision.BUY,
            ),
            ShoppingWishlistItem(
                id = "4",
                title = "Already Bought",
                priceLinden = 500,
                category = "Outfits",
                decision = WishlistDecision.PURCHASED,
            ),
        )

        val ledger = listOf(
            PaymentNotice(
                id = 1L,
                amount = 200,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Earlier Store",
                isResident = false,
                timestampMs = nowMs - 60_000L,
            ),
            PaymentNotice(
                id = 2L,
                amount = 999,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.FAILED,
                targetId = null,
                targetName = "Failed Payment",
                isResident = false,
                timestampMs = nowMs - 30_000L,
            ),
            PaymentNotice(
                id = 3L,
                amount = 500,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Yesterday Store",
                isResident = false,
                timestampMs = yesterdayMs,
            ),
            PaymentNotice(
                id = 4L,
                amount = 400,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Tip Jar",
                isResident = false,
                timestampMs = nowMs - 10_000L,
            ),
        )

        // Under cap: 200 today + 650 planned = 850 <= 1000 cap
        val underCap = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = ledger,
            config = LindenSpendGuardrailConfig(
                dailyCapLinden = 1_000,
                singlePaymentThresholdLinden = 500,
                mode = SpendGuardrailMode.SOFT_WARNING,
            ),
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
        )
        assertEquals(650, underCap.plannedBuyLinden)
        assertEquals(2, underCap.buyCount)
        assertEquals(1, underCap.skippedCount)
        assertEquals(1, underCap.purchasedCount)
        assertEquals(200, underCap.todayOutflowLinden)
        assertEquals(850, underCap.combinedProjectedLinden)
        assertEquals(150, underCap.remainingDailyCapLinden)
        assertEquals(0, underCap.overDailyCapLinden)
        assertFalse(underCap.exceedsDailyCap)
        assertFalse(underCap.exceedsSinglePaymentThreshold)
        assertFalse(underCap.isHardBlocked)
        assertEquals(0.85f, underCap.progressFraction, 0.001f)

        // Over cap in HARD_BLOCK mode: 200 today + 650 planned = 850 > 800 cap
        val overCap = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = ledger,
            config = LindenSpendGuardrailConfig(
                dailyCapLinden = 800,
                singlePaymentThresholdLinden = 350,
                mode = SpendGuardrailMode.HARD_BLOCK,
            ),
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
        )
        assertTrue(overCap.exceedsDailyCap)
        assertTrue(overCap.exceedsSinglePaymentThreshold)
        assertTrue(overCap.isHardBlocked)
        assertEquals(0, overCap.remainingDailyCapLinden)
        assertEquals(50, overCap.overDailyCapLinden)
        assertEquals(1f, overCap.progressFraction, 0.001f)

        // Uncapped config (dailyCapLinden == 0)
        val uncapped = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = ledger,
            config = LindenSpendGuardrailConfig(dailyCapLinden = 0),
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
        )
        assertFalse(uncapped.hasDailyCap)
        assertFalse(uncapped.exceedsDailyCap)
        assertEquals(0f, uncapped.progressFraction, 0.001f)
    }

    @Test
    fun `compareByCategory computes price deltas and savings across demos`() {
        val items = listOf(
            ShoppingWishlistItem(id = "h1", title = "Velvet Wave Hair", priceLinden = 350, category = "Hair", decision = WishlistDecision.BUY),
            ShoppingWishlistItem(id = "h2", title = "Solstice Bob Hair", priceLinden = 420, category = "Hair", decision = WishlistDecision.SKIPPED),
            ShoppingWishlistItem(id = "b1", title = "Combat Lace Boots", priceLinden = 300, category = "Boots", decision = WishlistDecision.BUY),
        )
        val comparisons = ShoppingWishlistReducer.compareByCategory(items)
        assertEquals(2, comparisons.size)

        val hair = comparisons[0]
        assertEquals("Hair", hair.category)
        assertEquals(350, hair.lowestPriceLinden)
        assertEquals(420, hair.highestPriceLinden)
        assertEquals("h1", hair.buyWinner?.id)
        assertEquals(0, hair.items[0].deltaFromLowestLinden)
        assertEquals(70, hair.items[0].savingsFromHighestLinden)
        assertEquals(70, hair.items[1].deltaFromLowestLinden)
        assertEquals(0, hair.items[1].savingsFromHighestLinden)
    }

    @Test
    fun `findMatchingForPurchase matches by vendorObjectId or title and ignores already purchased`() {
        val items = listOf(
            ShoppingWishlistItem(id = "1", title = "Velvet Wave Hair", priceLinden = 350, vendorObjectId = "obj-1", decision = WishlistDecision.BUY),
            ShoppingWishlistItem(id = "2", title = "Done Hair", priceLinden = 200, vendorObjectId = "obj-2", decision = WishlistDecision.PURCHASED),
        )
        assertEquals("1", ShoppingWishlistReducer.findMatchingForPurchase(items, "obj-1", "Other", 350)?.id)
        assertEquals("1", ShoppingWishlistReducer.findMatchingForPurchase(items, null, "Velvet Wave Hair", 350)?.id)
        assertNull(ShoppingWishlistReducer.findMatchingForPurchase(items, "obj-2", "Done Hair", 200))
        assertNotNull(ShoppingWishlistReducer.findMatchingForPurchase(items, null, "Velvet Wave", 350))
    }

    @Test
    fun `disk byte reporting handles missing dir, canonical multi-grid scopes, fallback scopes, and clears`() {
        val missingDir = File(tempFolder.root, "wishlists_not_created_yet")
        val missingStore = ShoppingWishlistStore(missingDir)
        assertTrue(missingStore.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, missingStore.sharedLegacyBytesOnDisk())
        assertEquals(0L, missingStore.totalBytesOnDisk())
        assertFalse("Reading byte counts must not create missing storageDir", missingDir.exists())

        val dir = tempFolder.newFolder("wishlists_bytes")
        val store = ShoppingWishlistStore(dir)
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())

        val sampleA = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Velvet Wave Hair",
            creatorName = "Aurelia Hair",
            priceLinden = 350,
            storeSlurl = "secondlife://Fameshed/128/144/25",
            regionName = "Fameshed",
            nowMs = 1_000L,
        ).first
        val sampleB = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Combat Lace Boots",
            creatorName = "Nyx Studio",
            priceLinden = 300,
            storeSlurl = "secondlife://Uber/84/210/25",
            regionName = "Uber",
            nowMs = 2_000L,
        ).first

        store.save(accountAgniA, sampleA)
        store.save(accountAgniB, sampleB)
        store.save(accountOsgridA, sampleA)
        val fallbackScope = "legacy-non-canonical-wishlist-scope"
        store.save(fallbackScope, sampleB)

        val agniABytes = requireNotNull(store.fileForAccount(accountAgniA)).length()
        val agniBBytes = requireNotNull(store.fileForAccount(accountAgniB)).length()
        val osgridABytes = requireNotNull(store.fileForAccount(accountOsgridA)).length()
        val fallbackBytes = requireNotNull(store.fileForAccount(fallbackScope)).length()
        assertTrue(agniABytes > 0L)
        assertTrue(agniBBytes > 0L)
        assertTrue(osgridABytes > 0L)
        assertTrue(fallbackBytes > 0L)

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(2, perGrid.size)
        assertEquals(agniABytes + agniBBytes, perGrid["secondlife_agni"])
        assertEquals(osgridABytes, perGrid["osgrid_org"])
        assertEquals(fallbackBytes, store.sharedLegacyBytesOnDisk())
        assertEquals(agniABytes + agniBBytes + osgridABytes + fallbackBytes, store.totalBytesOnDisk())

        // Clearing one canonical account reduces only its grid's canonical bytes
        store.clearAccount(accountAgniA)
        assertEquals(agniBBytes, store.perGridBytesOnDisk()["secondlife_agni"])
        assertEquals(osgridABytes, store.perGridBytesOnDisk()["osgrid_org"])
        assertEquals(fallbackBytes, store.sharedLegacyBytesOnDisk())
        assertEquals(agniBBytes + osgridABytes + fallbackBytes, store.totalBytesOnDisk())

        // Clearing a canonical grid removes its entry while preserving other grids and fallback
        store.clearGrid("secondlife_agni")
        assertFalse(store.perGridBytesOnDisk().containsKey("secondlife_agni"))
        assertEquals(osgridABytes, store.perGridBytesOnDisk()["osgrid_org"])
        assertEquals(fallbackBytes, store.sharedLegacyBytesOnDisk())
        assertEquals(osgridABytes + fallbackBytes, store.totalBytesOnDisk())

        // Clearing all grids resets everything to empty / 0L
        store.clearAllGrids()
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(0L, store.totalBytesOnDisk())
    }

    @Test
    fun `restoreItem reinserts removed item at prior index and clamps out of bounds`() {
        val itemA = ShoppingWishlistItem(id = "a", title = "Item A", priceLinden = 100)
        val itemB = ShoppingWishlistItem(id = "b", title = "Item B", priceLinden = 200)
        val itemC = ShoppingWishlistItem(id = "c", title = "Item C", priceLinden = 300)
        val initial = ShoppingWishlistSnapshot(items = listOf(itemA, itemB, itemC))

        val removed = ShoppingWishlistReducer.removeItem(initial, "b")
        assertEquals(listOf("a", "c"), removed.items.map { it.id })

        val restored = ShoppingWishlistReducer.restoreItem(removed, itemB, index = 1)
        assertEquals(listOf("a", "b", "c"), restored.items.map { it.id })

        // Restoring an already-present item deduplicates without growing the list.
        val deduplicated = ShoppingWishlistReducer.restoreItem(restored, itemB, index = 0)
        assertEquals(listOf("b", "a", "c"), deduplicated.items.map { it.id })

        // Out-of-bounds indices clamp cleanly to [0, size].
        val clampedEnd = ShoppingWishlistReducer.restoreItem(removed, itemB, index = 99)
        assertEquals(listOf("a", "c", "b"), clampedEnd.items.map { it.id })

        val clampedStart = ShoppingWishlistReducer.restoreItem(removed, itemB, index = -5)
        assertEquals(listOf("b", "a", "c"), clampedStart.items.map { it.id })
    }

    @Test
    fun `budget calculator evaluates monthly cap headroom and balance runway delta`() {
        val nowMs = java.time.ZonedDateTime.of(2026, 4, 15, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val items = listOf(
            ShoppingWishlistItem(id = "1", title = "Velvet Gown", priceLinden = 1_800, decision = WishlistDecision.BUY),
            ShoppingWishlistItem(id = "2", title = "Skipped Boots", priceLinden = 900, decision = WishlistDecision.SKIPPED),
        )
        // 30-day outflow of 30,000 L$ -> 1,000 L$/day average burn; 24,000 L$ balance -> 24 days runway.
        // Monthly spend so far = 19,000 L$; with 1,800 L$ wishlist BUY -> 20,800 L$ > 20,000 L$ monthly cap.
        val ledger = listOf(
            PaymentNotice(
                id = 1L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Rent Box",
                isResident = false,
                amount = 19_000,
                timestampMs = nowMs - 2L * 86_400_000L,
            ),
            PaymentNotice(
                id = 2L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Earlier Shop",
                isResident = false,
                amount = 11_000,
                timestampMs = nowMs - 20L * 86_400_000L,
            ),
            PaymentNotice(
                id = 3L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.FAILED,
                targetId = null,
                targetName = "Failed Vendor",
                isResident = false,
                amount = 50_000,
                timestampMs = nowMs - 1L * 86_400_000L,
            ),
        )

        val rollup = ShoppingWishlistBudgetCalculator.calculate(
            items = items,
            ledger = ledger,
            config = LindenSpendGuardrailConfig(
                dailyCapLinden = 0,
                monthlyCapLinden = 20_000,
                budgetResetDayOfMonth = 1,
                mode = SpendGuardrailMode.HARD_BLOCK,
            ),
            nowMs = nowMs,
            zoneId = ZoneOffset.UTC,
            currentBalanceLinden = 24_000,
        )

        assertEquals(1_800, rollup.plannedBuyLinden)
        assertEquals(19_000, rollup.monthlyOutflowLinden)
        assertEquals(20_800, rollup.combinedProjectedMonthlyLinden)
        assertTrue(rollup.hasMonthlyCap)
        assertTrue(rollup.exceedsMonthlyCap)
        assertTrue(rollup.exceedsAnyBudgetCap)
        assertEquals(0, rollup.remainingMonthlyCapLinden)
        assertEquals(800, rollup.overMonthlyCapLinden)
        assertTrue(rollup.isHardBlocked)

        val runway = requireNotNull(rollup.balanceRunway)
        assertEquals(BalanceRunwayStatus.BURNING, runway.status)
        assertEquals(24, runway.daysRemaining)
        assertEquals(1_800, runway.wishlistBuyLinden)
        assertEquals(2, runway.wishlistRunwayDeltaDays)
    }

    @Test
    fun `store persists sale countdown and linked hunt stop and decodes legacy json without them`() {
        val dir = tempFolder.newFolder("wishlists_sales")
        val store = ShoppingWishlistStore(dir)
        val deadlineMs = 1_800_000_000_000L

        val (snap1, item) = ShoppingWishlistReducer.pinOrUpdateItem(
            snapshot = ShoppingWishlistSnapshot(),
            title = "Weekend Cyber Jacket",
            creatorName = "Neon Atelier",
            priceLinden = 60,
            storeSlurl = "secondlife://FiftyLinden/100/120/25",
            regionName = "FiftyLinden",
            x = 100,
            y = 120,
            z = 25,
            gridScope = "secondlife_agni",
            category = "Outfits",
            nowMs = 1_000L,
            saleEndsAtMs = deadlineMs,
            reminderLeadTimeMinutes = 45,
            linkedHuntStopId = "hunt-stop-7",
        )
        store.save(accountAgniA, snap1)

        val reloaded = ShoppingWishlistStore(dir).load(accountAgniA).items.single()
        assertEquals(item.id, reloaded.id)
        assertEquals(deadlineMs, reloaded.saleEndsAtMs)
        assertEquals(45, reloaded.reminderLeadTimeMinutes)
        assertEquals("hunt-stop-7", reloaded.linkedHuntStopId)

        // Legacy JSON payload omitting new optional fields still decodes cleanly.
        val legacyJson = """
            {
              "schemaVersion": 1,
              "items": [
                {
                  "id": "legacy-1",
                  "title": "Classic Dress",
                  "creatorName": "Old Store",
                  "priceLinden": 250,
                  "storeSlurl": "secondlife://Ahern/128/128/25",
                  "regionName": "Ahern",
                  "x": 128,
                  "y": 128,
                  "z": 25,
                  "gridScope": "secondlife_agni",
                  "category": "Outfits",
                  "decision": "BUY"
                }
              ]
            }
        """.trimIndent()
        val decodedLegacy = requireNotNull(ShoppingWishlistStore.decode(legacyJson))
        assertEquals(1, decodedLegacy.items.size)
        val legacyItem = decodedLegacy.items.single()
        assertEquals("legacy-1", legacyItem.id)
        assertNull(legacyItem.saleEndsAtMs)
        assertNull(legacyItem.reminderLeadTimeMinutes)
        assertNull(legacyItem.linkedHuntStopId)
    }

    @Test
    fun `expiringSoonItems and sortBySaleDeadline prioritize urgent active sales`() {
        val nowMs = 1_750_000_000_000L
        val hourMs = 60L * 60L * 1000L
        val urgent = ShoppingWishlistItem(
            id = "urgent",
            title = "Flash Boots",
            priceLinden = 50,
            category = "Boots",
            decision = WishlistDecision.CONSIDERING,
            saleEndsAtMs = nowMs + 2 * hourMs,
        )
        val later = ShoppingWishlistItem(
            id = "later",
            title = "Weekend Hair",
            priceLinden = 75,
            category = "Hair",
            decision = WishlistDecision.BUY,
            saleEndsAtMs = nowMs + 20 * hourMs,
        )
        val farFuture = ShoppingWishlistItem(
            id = "far",
            title = "Next Week Gown",
            priceLinden = 200,
            category = "Outfits",
            decision = WishlistDecision.CONSIDERING,
            saleEndsAtMs = nowMs + 72 * hourMs,
        )
        val expired = ShoppingWishlistItem(
            id = "expired",
            title = "Ended Sale",
            priceLinden = 50,
            category = "Hair",
            decision = WishlistDecision.CONSIDERING,
            saleEndsAtMs = nowMs - hourMs,
        )
        val purchasedUrgent = ShoppingWishlistItem(
            id = "purchased",
            title = "Already Bought Sale",
            priceLinden = 50,
            category = "Hair",
            decision = WishlistDecision.PURCHASED,
            saleEndsAtMs = nowMs + hourMs,
        )
        val noSale = ShoppingWishlistItem(
            id = "none",
            title = "Regular Item",
            priceLinden = 300,
            category = "Hair",
            decision = WishlistDecision.BUY,
            saleEndsAtMs = null,
        )

        val all = listOf(noSale, expired, farFuture, purchasedUrgent, later, urgent)
        val expiring = ShoppingWishlistReducer.expiringSoonItems(all, nowMs = nowMs)
        assertEquals(listOf("urgent", "later"), expiring.map { it.id })

        val sorted = ShoppingWishlistReducer.sortBySaleDeadline(all, nowMs = nowMs)
        assertEquals(listOf("purchased", "urgent", "later", "far", "none", "expired"), sorted.map { it.id })
    }
}
