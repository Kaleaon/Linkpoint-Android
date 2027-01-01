package app.linkpoint.viewer

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.data.BalanceRunwayStatus
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.ui.GuardrailInputError
import app.linkpoint.viewer.ui.LindenPaymentModalDefaults
import app.linkpoint.viewer.ui.ObjectBuySheetLogic
import app.linkpoint.viewer.ui.PaymentModalStep
import app.linkpoint.viewer.ui.TopRecipientTotal
import app.linkpoint.viewer.ui.TransactionsLogic
import app.linkpoint.viewer.ui.TransactionsTimeWindow
import app.linkpoint.viewer.ui.validateSpendGuardrailsInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class LindenSpendGuardrailsTest {
    private val utc = ZoneOffset.UTC
    private val baseDayStartMs = LocalDate.of(2026, 6, 15).atStartOfDay(utc).toInstant().toEpochMilli()
    private val nowMs = baseDayStartMs + 12 * 3_600_000L // 12:00:00 UTC

    private fun outgoingNotice(
        id: Long,
        amount: Int,
        timestampMs: Long,
        targetId: UUID? = UUID.randomUUID(),
        targetName: String = "Vendor",
        status: PaymentStatus = PaymentStatus.CONFIRMED,
        isResident: Boolean = false,
    ): PaymentNotice = PaymentNotice(
        id = id,
        direction = PaymentDirection.OUTGOING,
        status = status,
        targetId = targetId,
        targetName = targetName,
        isResident = isResident,
        amount = amount,
        timestampMs = timestampMs,
    )

    @Test
    fun configRoundTripsJsonAndClampsOutOfRangeValues() {
        val raw = LindenSpendGuardrailConfig(
            dailyCapLinden = -50,
            singlePaymentThresholdLinden = 99_999_999,
            mode = SpendGuardrailMode.HARD_BLOCK,
            duplicateWindowSeconds = 9_999,
        )
        val restored = LindenSpendGuardrailConfig.fromJson(raw.toJson())
        assertEquals(0, restored.dailyCapLinden)
        assertEquals(LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT, restored.singlePaymentThresholdLinden)
        assertEquals(SpendGuardrailMode.HARD_BLOCK, restored.mode)
        assertEquals(LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS, restored.duplicateWindowSeconds)

        // Malformed JSON falls back to safe defaults
        assertEquals(LindenSpendGuardrailConfig(), LindenSpendGuardrailConfig.fromJson("{broken"))
    }

    @Test
    fun dailyOutflowExcludesFailedIncomingAndPriorDays() {
        val yesterdayMs = baseDayStartMs - 3_600_000L
        val notices = listOf(
            outgoingNotice(id = 1L, amount = 200, timestampMs = nowMs - 600_000L, status = PaymentStatus.CONFIRMED),
            outgoingNotice(id = 2L, amount = 150, timestampMs = nowMs - 300_000L, status = PaymentStatus.SENT),
            outgoingNotice(id = 3L, amount = 999, timestampMs = nowMs - 120_000L, status = PaymentStatus.FAILED),
            outgoingNotice(id = 4L, amount = 400, timestampMs = yesterdayMs, status = PaymentStatus.CONFIRMED),
            PaymentNotice(
                id = 5L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = UUID.randomUUID(),
                targetName = "Friend",
                isResident = true,
                amount = 500,
                timestampMs = nowMs - 60_000L,
            ),
        )

        assertEquals(
            350,
            LindenSpendGuardrailEvaluator.computeTodayOutflow(notices, nowMs = nowMs, zoneId = utc),
        )
    }

    @Test
    fun softWarningAndHardBlockDailyAndSingleLimitsWorkAsExpected() {
        val ledger = listOf(
            outgoingNotice(id = 1L, amount = 400, timestampMs = nowMs - 1_000_000L),
        )
        val softConfig = LindenSpendGuardrailConfig(
            dailyCapLinden = 500,
            singlePaymentThresholdLinden = 250,
            mode = SpendGuardrailMode.SOFT_WARNING,
            duplicateWindowSeconds = 60,
        )
        val softEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 150,
            targetId = UUID.randomUUID(),
            targetName = "Shop",
            ledger = ledger,
            config = softConfig,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertEquals(400, softEval.todayOutflowLinden)
        assertEquals(550, softEval.projectedDailyOutflowLinden)
        assertTrue(softEval.exceedsDailyCap)
        assertFalse(softEval.exceedsSinglePaymentThreshold)
        assertFalse(softEval.isHardBlocked)
        assertTrue(softEval.requiresExplicitConfirmation)

        // Same scenario in HARD_BLOCK mode blocks outright
        val hardEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 150,
            targetId = UUID.randomUUID(),
            targetName = "Shop",
            ledger = ledger,
            config = softConfig.copy(mode = SpendGuardrailMode.HARD_BLOCK),
            nowMs = nowMs,
            zoneId = utc,
        )
        assertTrue(hardEval.isHardBlocked)
        assertFalse(hardEval.requiresExplicitConfirmation)

        // Single-payment threshold check
        val singleEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 250,
            targetId = UUID.randomUUID(),
            targetName = "Big Vendor",
            ledger = emptyList(),
            config = softConfig,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertFalse(singleEval.exceedsDailyCap)
        assertTrue(singleEval.exceedsSinglePaymentThreshold)
        assertTrue(singleEval.requiresExplicitConfirmation)
    }

    @Test
    fun rapidDuplicateDetectionMatchesTargetAndAmountWithinWindowAndIgnoresFailed() {
        val targetId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val recentConfirmed = outgoingNotice(
            id = 10L,
            amount = 50,
            timestampMs = nowMs - 20_000L,
            targetId = targetId,
            targetName = "Tip Jar",
            status = PaymentStatus.CONFIRMED,
        )
        val failedAttempt = outgoingNotice(
            id = 11L,
            amount = 75,
            timestampMs = nowMs - 10_000L,
            targetId = targetId,
            targetName = "Tip Jar",
            status = PaymentStatus.FAILED,
        )
        val staleConfirmed = outgoingNotice(
            id = 12L,
            amount = 25,
            timestampMs = nowMs - 120_000L,
            targetId = targetId,
            targetName = "Tip Jar",
            status = PaymentStatus.CONFIRMED,
        )
        val ledger = listOf(recentConfirmed, failedAttempt, staleConfirmed)
        val config = LindenSpendGuardrailConfig(duplicateWindowSeconds = 60)

        // Exact match within 60s window triggers duplicate warning
        val dupEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 50,
            targetId = targetId,
            targetName = "Tip Jar",
            ledger = ledger,
            config = config,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertNotNull(dupEval.recentDuplicate)
        assertEquals(10L, dupEval.recentDuplicate?.id)
        assertTrue(dupEval.requiresExplicitConfirmation)
        assertFalse(dupEval.isHardBlocked)

        // Failed payment does not trigger duplicate warning
        val failedEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 75,
            targetId = targetId,
            targetName = "Tip Jar",
            ledger = ledger,
            config = config,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertNull(failedEval.recentDuplicate)
        assertFalse(failedEval.requiresExplicitConfirmation)

        // Outside 60s window does not trigger duplicate warning
        val staleEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 25,
            targetId = targetId,
            targetName = "Tip Jar",
            ledger = ledger,
            config = config,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertNull(staleEval.recentDuplicate)
    }

    @Test
    fun paymentModalAndObjectBuyGateConfirmationOnGuardrails() {
        val valid = PaymentValidationResult.Valid(100)

        // LindenPaymentModalDefaults
        assertFalse(
            LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                step = PaymentModalStep.CONFIRM,
                validation = valid,
                guardrailBlocked = true,
            ),
        )
        assertFalse(
            LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                step = PaymentModalStep.CONFIRM,
                validation = valid,
                requiresGuardrailAck = true,
                guardrailAcknowledged = false,
            ),
        )
        assertTrue(
            LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                step = PaymentModalStep.CONFIRM,
                validation = valid,
                requiresGuardrailAck = true,
                guardrailAcknowledged = true,
            ),
        )

        // ObjectBuySheetLogic
        assertFalse(
            ObjectBuySheetLogic.canConfirmPurchase(
                price = 100,
                saleType = 2,
                balance = 500,
                contentsLoaded = true,
                submitting = false,
                guardrailBlocked = true,
            ),
        )
        assertFalse(
            ObjectBuySheetLogic.canConfirmPurchase(
                price = 100,
                saleType = 2,
                balance = 500,
                contentsLoaded = true,
                submitting = false,
                requiresGuardrailAck = true,
                guardrailAcknowledged = false,
            ),
        )
        assertTrue(
            ObjectBuySheetLogic.canConfirmPurchase(
                price = 100,
                saleType = 2,
                balance = 500,
                contentsLoaded = true,
                submitting = false,
                requiresGuardrailAck = true,
                guardrailAcknowledged = true,
            ),
        )
    }

    @Test
    fun transactionsLogicFiltersTimeWindowsComputesTopRecipientsAndCsvFilename() {
        val day0 = nowMs - 1_000L
        val day5 = nowMs - 5L * 86_400_000L
        val day20 = nowMs - 20L * 86_400_000L
        val day45 = nowMs - 45L * 86_400_000L

        val notices = listOf(
            outgoingNotice(id = 1L, amount = 100, timestampMs = day0, targetName = "Vendor A"),
            outgoingNotice(id = 2L, amount = 200, timestampMs = day5, targetName = "Vendor B"),
            outgoingNotice(id = 3L, amount = 150, timestampMs = day20, targetName = "Vendor A"),
            outgoingNotice(id = 4L, amount = 50, timestampMs = day45, targetName = "Old Shop"),
            outgoingNotice(id = 5L, amount = 900, timestampMs = day0, targetName = "Vendor C", status = PaymentStatus.FAILED),
        )

        assertEquals(
            listOf(1L),
            TransactionsLogic.filterNotices(
                notices = notices,
                subView = "all",
                query = "",
                timeWindow = TransactionsTimeWindow.SESSION,
                sessionNoticeIds = setOf(1L),
                nowMs = nowMs,
                zoneId = utc,
            ).map { it.id },
        )
        assertEquals(
            listOf(1L, 5L),
            TransactionsLogic.filterNotices(
                notices = notices,
                subView = "all",
                query = "",
                timeWindow = TransactionsTimeWindow.TODAY,
                nowMs = nowMs,
                zoneId = utc,
            ).map { it.id },
        )
        assertEquals(
            listOf(1L, 2L, 5L),
            TransactionsLogic.filterNotices(
                notices = notices,
                subView = "all",
                query = "",
                timeWindow = TransactionsTimeWindow.DAYS_7,
                nowMs = nowMs,
                zoneId = utc,
            ).map { it.id },
        )
        assertEquals(
            listOf(1L, 2L, 3L, 5L),
            TransactionsLogic.filterNotices(
                notices = notices,
                subView = "all",
                query = "",
                timeWindow = TransactionsTimeWindow.DAYS_30,
                nowMs = nowMs,
                zoneId = utc,
            ).map { it.id },
        )
        assertEquals(
            5,
            TransactionsLogic.filterNotices(
                notices = notices,
                subView = "all",
                query = "",
                timeWindow = TransactionsTimeWindow.ALL,
                nowMs = nowMs,
                zoneId = utc,
            ).size,
        )

        assertEquals(300, TransactionsLogic.computeRollingDaysOutflow(notices, days = 7L, nowMs = nowMs, zoneId = utc))
        assertEquals(
            listOf(
                TopRecipientTotal(name = "Vendor A", totalOutflow = 250, count = 2),
                TopRecipientTotal(name = "Vendor B", totalOutflow = 200, count = 1),
                TopRecipientTotal(name = "Old Shop", totalOutflow = 50, count = 1),
            ),
            TransactionsLogic.computeTopRecipients(notices, limit = 5),
        )
        assertEquals(
            "linkpoint-linden-ledger-2026-06-15.csv",
            TransactionsLogic.defaultCsvFilename(nowMs = nowMs, zoneId = utc),
        )
    }

    @Test
    fun `TransactionsLogic maps each time window to matching inflow and outflow labels and detects active filters`() {
        assertEquals(R.string.transactions_all_inflow, TransactionsLogic.inflowLabelRes(TransactionsTimeWindow.ALL))
        assertEquals(R.string.transactions_all_outflow, TransactionsLogic.outflowLabelRes(TransactionsTimeWindow.ALL))
        assertEquals(R.string.transactions_session_inflow, TransactionsLogic.inflowLabelRes(TransactionsTimeWindow.SESSION))
        assertEquals(R.string.transactions_session_outflow, TransactionsLogic.outflowLabelRes(TransactionsTimeWindow.SESSION))
        assertEquals(R.string.transactions_today_inflow, TransactionsLogic.inflowLabelRes(TransactionsTimeWindow.TODAY))
        assertEquals(R.string.transactions_today_outflow, TransactionsLogic.outflowLabelRes(TransactionsTimeWindow.TODAY))
        assertEquals(R.string.transactions_7d_inflow, TransactionsLogic.inflowLabelRes(TransactionsTimeWindow.DAYS_7))
        assertEquals(R.string.transactions_7d_outflow, TransactionsLogic.outflowLabelRes(TransactionsTimeWindow.DAYS_7))
        assertEquals(R.string.transactions_30d_inflow, TransactionsLogic.inflowLabelRes(TransactionsTimeWindow.DAYS_30))
        assertEquals(R.string.transactions_30d_outflow, TransactionsLogic.outflowLabelRes(TransactionsTimeWindow.DAYS_30))

        assertFalse(TransactionsLogic.isFiltered(subView = "all", query = ""))
        assertFalse(TransactionsLogic.isFiltered(subView = "ALL", query = "   "))
        assertTrue(TransactionsLogic.isFiltered(subView = "payments", query = ""))
        assertTrue(TransactionsLogic.isFiltered(subView = "receipts", query = ""))
        assertTrue(TransactionsLogic.isFiltered(subView = "all", query = "vendor"))
    }

    @Test
    fun `validateSpendGuardrailsInput rejects out-of-range limits instead of clamping`() {
        val validBoundary = validateSpendGuardrailsInput(
            dailyCapText = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT.toString(),
            singleLimitText = "0",
            duplicateWindowText = LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS.toString(),
        )
        assertTrue(validBoundary.isValid)
        assertEquals(LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT, validBoundary.dailyCapValue)
        assertEquals(0, validBoundary.singleLimitValue)
        assertEquals(LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS, validBoundary.duplicateWindowValue)

        val emptyMeansOff = validateSpendGuardrailsInput("", "", "")
        assertTrue(emptyMeansOff.isValid)
        assertEquals(0, emptyMeansOff.dailyCapValue)
        assertEquals(0, emptyMeansOff.singleLimitValue)
        assertEquals(0, emptyMeansOff.duplicateWindowValue)

        val outOfRange = validateSpendGuardrailsInput(
            dailyCapText = (LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT + 1).toString(),
            singleLimitText = "99999999",
            duplicateWindowText = (LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS + 1).toString(),
        )
        assertFalse(outOfRange.isValid)
        assertEquals(GuardrailInputError.EXCEEDS_MAX_LINDEN, outOfRange.dailyCapError)
        assertEquals(GuardrailInputError.EXCEEDS_MAX_LINDEN, outOfRange.singleLimitError)
        assertEquals(GuardrailInputError.EXCEEDS_MAX_DUPLICATE_WINDOW, outOfRange.duplicateWindowError)
        assertNull(outOfRange.dailyCapValue)
        assertNull(outOfRange.singleLimitValue)
        assertNull(outOfRange.duplicateWindowValue)
    }

    @Test
    fun `TransactionsLogic resolves validated HTTPS currency and history URLs per grid`() {
        val agni = TransactionsLogic.resolvePortalUrls(Grid.AGNI)
        assertEquals(Grid.AGNI.buyCurrencyUrl, agni.buyCurrencyUrl)
        assertEquals(Grid.AGNI.transactionHistoryUrl, agni.transactionHistoryUrl)
        assertTrue(agni.hasAnyPortal)

        val aditi = TransactionsLogic.resolvePortalUrls(Grid.ADITI)
        assertEquals(Grid.ADITI.buyCurrencyUrl, aditi.buyCurrencyUrl)
        assertEquals(Grid.ADITI.transactionHistoryUrl, aditi.transactionHistoryUrl)
        assertTrue(aditi.hasAnyPortal)

        for (openSimGrid in listOf(Grid.OSGRID, Grid.KITELY, Grid.LOCAL)) {
            val urls = TransactionsLogic.resolvePortalUrls(openSimGrid)
            assertNull("Expected no buyCurrencyUrl for ${openSimGrid.key}", urls.buyCurrencyUrl)
            assertNull("Expected no transactionHistoryUrl for ${openSimGrid.key}", urls.transactionHistoryUrl)
            assertFalse("Expected hasAnyPortal=false for ${openSimGrid.key}", urls.hasAnyPortal)
        }

        val customHttps = Grid(
            key = "custom_commerce",
            label = "Custom Grid",
            loginUrl = "https://login.example.org/",
            buyCurrencyUrl = "https://commerce.example.org/buy",
            transactionHistoryUrl = "https://commerce.example.org/history",
        )
        val customUrls = TransactionsLogic.resolvePortalUrls(customHttps)
        assertEquals("https://commerce.example.org/buy", customUrls.buyCurrencyUrl)
        assertEquals("https://commerce.example.org/history", customUrls.transactionHistoryUrl)
        assertTrue(customUrls.hasAnyPortal)

        val customInsecure = Grid(
            key = "custom_insecure",
            label = "Insecure Grid",
            loginUrl = "http://grid.example.org/",
            buyCurrencyUrl = "http://grid.example.org/buy",
            transactionHistoryUrl = "javascript:alert(1)",
        )
        val insecureUrls = TransactionsLogic.resolvePortalUrls(customInsecure)
        assertNull(insecureUrls.buyCurrencyUrl)
        assertNull(insecureUrls.transactionHistoryUrl)
        assertFalse(insecureUrls.hasAnyPortal)
    }

    @Test
    fun guardrailConfigJsonSupportsLegacyFourKeysAndNewBudgetFields() {
        val legacyJson = """
            {
              "daily_cap_linden": 1500,
              "single_payment_threshold_linden": 500,
              "mode": "HARD_BLOCK",
              "duplicate_window_seconds": 90
            }
        """.trimIndent()
        val parsedLegacy = LindenSpendGuardrailConfig.fromJson(legacyJson)
        assertEquals(1500, parsedLegacy.dailyCapLinden)
        assertEquals(0, parsedLegacy.weeklyCapLinden)
        assertEquals(0, parsedLegacy.monthlyCapLinden)
        assertEquals(LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY, parsedLegacy.budgetResetDayOfMonth)
        assertTrue(parsedLegacy.categoryMonthlyCaps.isEmpty())
        assertEquals(500, parsedLegacy.singlePaymentThresholdLinden)
        assertEquals(SpendGuardrailMode.HARD_BLOCK, parsedLegacy.mode)
        assertEquals(90, parsedLegacy.duplicateWindowSeconds)

        val extended = LindenSpendGuardrailConfig(
            dailyCapLinden = 2_000,
            weeklyCapLinden = 8_000,
            monthlyCapLinden = 25_000,
            budgetResetDayOfMonth = 15,
            categoryMonthlyCaps = mapOf(
                SpendCategory.SHOPPING_AND_FASHION to 10_000,
                SpendCategory.RENT_AND_LAND to 12_000,
            ),
            singlePaymentThresholdLinden = 1_000,
            mode = SpendGuardrailMode.SOFT_WARNING,
            duplicateWindowSeconds = 45,
        )
        val roundTripped = LindenSpendGuardrailConfig.fromJson(extended.toJson())
        assertEquals(extended, roundTripped)

        // Reset day clamping to 1..28
        assertEquals(1, extended.copy(budgetResetDayOfMonth = 0).clamped().budgetResetDayOfMonth)
        assertEquals(28, extended.copy(budgetResetDayOfMonth = 31).clamped().budgetResetDayOfMonth)
    }

    @Test
    fun spendCategoryClassifierCoversAllCategoriesAndManualOverride() {
        val rent = outgoingNotice(id = 1L, amount = 5_000, timestampMs = nowMs, targetName = "Mainland Tier Box")
        val shopping = outgoingNotice(id = 2L, amount = 350, timestampMs = nowMs, targetName = "CasperVend Boutique")
        val events = outgoingNotice(id = 3L, amount = 200, timestampMs = nowMs, targetName = "DJ Tip Jar")
        val uploads = outgoingNotice(id = 4L, amount = 10, timestampMs = nowMs, targetName = "Texture Upload Fee")
        val gift = outgoingNotice(id = 5L, amount = 500, timestampMs = nowMs, targetName = "Alice Resident", isResident = true)
        val other = outgoingNotice(id = 6L, amount = 100, timestampMs = nowMs, targetName = "System Terminal")

        assertEquals(SpendCategory.RENT_AND_LAND, SpendCategoryClassifier.resolve(rent))
        assertEquals(SpendCategory.SHOPPING_AND_FASHION, SpendCategoryClassifier.resolve(shopping))
        assertEquals(SpendCategory.EVENTS_AND_TIPS, SpendCategoryClassifier.resolve(events))
        assertEquals(SpendCategory.UPLOADS_AND_FEES, SpendCategoryClassifier.resolve(uploads))
        assertEquals(SpendCategory.GIFTS_AND_TRANSFERS, SpendCategoryClassifier.resolve(gift))
        assertEquals(SpendCategory.OTHER, SpendCategoryClassifier.resolve(other))

        val overridden = other.copy(categoryOverride = SpendCategory.RENT_AND_LAND)
        assertEquals(SpendCategory.RENT_AND_LAND, SpendCategoryClassifier.resolve(overridden))
        assertEquals(SpendCategory.OTHER, SpendCategoryClassifier.classifyAutomatic(overridden))
    }

    @Test
    fun evaluatorComputesWeeklyMonthlyCyclesAndEnforcesWeeklyMonthlyCategoryCaps() {
        // Wednesday 2026-04-15 12:00 UTC
        val refNowMs = java.time.ZonedDateTime.of(2026, 4, 15, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        val mondaySameWeekMs = java.time.ZonedDateTime.of(2026, 4, 13, 9, 0, 0, 0, utc).toInstant().toEpochMilli()
        val prevSundayMs = java.time.ZonedDateTime.of(2026, 4, 12, 23, 0, 0, 0, utc).toInstant().toEpochMilli()
        val prevCycleMs = java.time.ZonedDateTime.of(2026, 3, 14, 12, 0, 0, 0, utc).toInstant().toEpochMilli()

        val ledger = listOf(
            outgoingNotice(id = 1L, amount = 1_200, timestampMs = mondaySameWeekMs, targetName = "CasperVend Dress"),
            outgoingNotice(id = 2L, amount = 3_000, timestampMs = prevSundayMs, targetName = "Mainland Tier Box"),
            outgoingNotice(id = 3L, amount = 9_999, timestampMs = prevCycleMs, targetName = "Old Cycle Rent"),
            outgoingNotice(id = 4L, amount = 50_000, timestampMs = refNowMs, targetName = "Failed Vendor", status = PaymentStatus.FAILED),
        )

        // Weekly outflow includes Monday (1200), excludes previous Sunday and FAILED
        assertEquals(1_200, LindenSpendGuardrailEvaluator.computeWeeklyOutflow(ledger, nowMs = refNowMs, zoneId = utc))

        // Monthly cycle with resetDay=15 on 2026-04-15 starts 2026-04-15, so prior days are excluded
        val cycle15 = LindenSpendGuardrailEvaluator.currentMonthlyCycle(java.time.LocalDate.of(2026, 4, 15), resetDayOfMonth = 15)
        assertEquals(java.time.LocalDate.of(2026, 4, 15), cycle15.startDateInclusive)
        assertEquals(java.time.LocalDate.of(2026, 5, 15), cycle15.nextResetDateExclusive)
        assertEquals(0, LindenSpendGuardrailEvaluator.computeMonthlyOutflow(ledger, resetDayOfMonth = 15, nowMs = refNowMs, zoneId = utc))

        // Monthly cycle with resetDay=1 includes April 12 + April 13 = 4200, excludes March 14 and FAILED
        assertEquals(4_200, LindenSpendGuardrailEvaluator.computeMonthlyOutflow(ledger, resetDayOfMonth = 1, nowMs = refNowMs, zoneId = utc))

        val config = LindenSpendGuardrailConfig(
            weeklyCapLinden = 1_500,
            monthlyCapLinden = 4_500,
            budgetResetDayOfMonth = 1,
            categoryMonthlyCaps = mapOf(SpendCategory.SHOPPING_AND_FASHION to 1_400),
            mode = SpendGuardrailMode.HARD_BLOCK,
        )
        val eval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 400,
            targetId = UUID.randomUUID(),
            targetName = "CasperVend Shoes",
            ledger = ledger,
            config = config,
            nowMs = refNowMs,
            zoneId = utc,
            category = SpendCategory.SHOPPING_AND_FASHION,
        )
        assertTrue(eval.exceedsWeeklyCap)
        assertEquals(1_600, eval.projectedWeeklyOutflowLinden)
        assertTrue(eval.exceedsMonthlyCap)
        assertEquals(4_600, eval.projectedMonthlyOutflowLinden)
        assertTrue(eval.exceedsCategoryMonthlyCap)
        assertEquals(1_600, eval.projectedCategoryMonthlyOutflowLinden)
        assertTrue(eval.isHardBlocked)

        val softEval = LindenSpendGuardrailEvaluator.evaluate(
            amount = 400,
            targetId = UUID.randomUUID(),
            targetName = "CasperVend Shoes",
            ledger = ledger,
            config = config.copy(mode = SpendGuardrailMode.SOFT_WARNING),
            nowMs = refNowMs,
            zoneId = utc,
            category = SpendCategory.SHOPPING_AND_FASHION,
        )
        assertFalse(softEval.isHardBlocked)
        assertTrue(softEval.requiresExplicitConfirmation)
    }

    @Test
    fun balanceRunwayHandlesBurningStableGrowingZeroAndUnavailableStates() {
        val refNowMs = java.time.ZonedDateTime.of(2026, 4, 15, 12, 0, 0, 0, utc).toInstant().toEpochMilli()

        // Unavailable balance
        val unavailable = LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = null,
            notices = emptyList(),
            nowMs = refNowMs,
            zoneId = utc,
        )
        assertEquals(BalanceRunwayStatus.BALANCE_UNAVAILABLE, unavailable.status)
        assertNull(unavailable.daysRemaining)

        // Zero balance
        val zeroBal = LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = 0,
            notices = emptyList(),
            nowMs = refNowMs,
            zoneId = utc,
        )
        assertEquals(BalanceRunwayStatus.ZERO_BALANCE, zeroBal.status)
        assertEquals(0, zeroBal.daysRemaining)

        // Stable zero burn (no spend)
        val stable = LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = 5_000,
            notices = emptyList(),
            nowMs = refNowMs,
            zoneId = utc,
        )
        assertEquals(BalanceRunwayStatus.STABLE_ZERO_BURN, stable.status)
        assertNull(stable.daysRemaining)

        // Growing (inflow > outflow) — no divide by zero
        val growingNotices = listOf(
            PaymentNotice(
                id = 10L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = null,
                targetName = "Buyer",
                isResident = true,
                amount = 6_000,
                timestampMs = refNowMs - 86_400_000L,
            ),
            outgoingNotice(id = 11L, amount = 1_000, timestampMs = refNowMs - 86_400_000L, targetName = "Shop"),
        )
        val growing = LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = 10_000,
            notices = growingNotices,
            nowMs = refNowMs,
            zoneId = utc,
        )
        assertEquals(BalanceRunwayStatus.GROWING, growing.status)
        assertNull(growing.daysRemaining)
        assertEquals(5_000, growing.rolling30DayNetLinden)

        // Burning: 15,000 outflow over 30d = 500/day; 10,000 balance = 20 days; 1,500 wishlist BUY = 3 day delta
        val burningNotices = listOf(
            outgoingNotice(id = 12L, amount = 15_000, timestampMs = refNowMs - 2L * 86_400_000L, targetName = "Rent Box"),
            outgoingNotice(id = 13L, amount = 99_000, timestampMs = refNowMs - 2L * 86_400_000L, targetName = "Failed", status = PaymentStatus.FAILED),
        )
        val burning = LindenSpendGuardrailEvaluator.computeBalanceRunway(
            currentBalanceLinden = 10_000,
            notices = burningNotices,
            wishlistBuyLinden = 1_500,
            nowMs = refNowMs,
            zoneId = utc,
        )
        assertEquals(BalanceRunwayStatus.BURNING, burning.status)
        assertEquals(20, burning.daysRemaining)
        assertEquals(500, burning.avgDailyNetBurnRounded)
        assertEquals(java.time.LocalDate.of(2026, 5, 5), burning.estimatedZeroDate)
        assertEquals(3, burning.wishlistRunwayDeltaDays)
    }

    @Test
    fun transactionsLogicFiltersByCategory() {
        val rent = outgoingNotice(id = 1L, amount = 5_000, timestampMs = nowMs, targetName = "Mainland Tier Box")
        val shop = outgoingNotice(id = 2L, amount = 350, timestampMs = nowMs, targetName = "CasperVend Boutique")
        val notices = listOf(rent, shop)

        assertTrue(TransactionsLogic.isFiltered("all", "", SpendCategory.RENT_AND_LAND))
        val onlyRent = TransactionsLogic.filterNotices(
            notices = notices,
            subView = "all",
            query = "",
            categoryFilter = SpendCategory.RENT_AND_LAND,
            nowMs = nowMs,
            zoneId = utc,
        )
        assertEquals(listOf(1L), onlyRent.map { it.id })
    }
}
