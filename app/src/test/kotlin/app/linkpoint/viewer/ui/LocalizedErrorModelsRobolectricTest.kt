package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.LandHoldingsState
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintReason
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR
import app.linkpoint.feature.social.R as SocialR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class LocalizedErrorModelsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun germanContext(): Context {
        val base = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(Locale.GERMAN)
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun offlineColladaFailureDoesNotExposeRawExceptionDetails() {
        val context = germanContext()
        val rawDetail = "private-file-identifier-6a0995"
        val message = formatOfflineColladaExportError(context.resources, IllegalStateException(rawDetail))
        assertFalse(message.contains(rawDetail))
        assertTrue(message.contains(context.getString(BuildStudioR.string.shell_dest_unknown_error)))
    }

    @Test
    fun offlineColladaStorageFailureKeepsLocalizedCapacityDetails() {
        val context = germanContext()
        val message = formatOfflineColladaExportError(context.resources, InsufficientColladaStorageException(0L, 1024L))
        assertEquals(
            context.getString(
                BuildStudioR.string.offline_build_collada_insufficient_storage_error,
                AssetCacheManager.formatBytes(1024L),
                AssetCacheManager.formatBytes(0L),
            ),
            message,
        )
    }

    @Test
    fun formatScriptLintDiagnosticLocalizesAllReasonsAndSeveritiesInGerman() {
        val deContext = germanContext()
        val reasons = listOf(
            ScriptLintReason.UnterminatedLslBlockComment,
            ScriptLintReason.UnterminatedSluaBlockComment,
            ScriptLintReason.UnterminatedMultiLineString,
            ScriptLintReason.UnterminatedString,
            ScriptLintReason.UnexpectedClosingDelimiter(')', '('),
            ScriptLintReason.MismatchedClosingDelimiter(']', ')', '(', 3),
            ScriptLintReason.UnclosedDelimiter('{', '}'),
            ScriptLintReason.UnknownLslFunction("llBogus"),
            ScriptLintReason.UnknownSluaFunction("ll.Bogus"),
            ScriptLintReason.WrongArgCount("llSay", 2, 1, "llSay(integer channel, string msg)"),
            ScriptLintReason.MissingSemicolon,
            ScriptLintReason.SluaUnexpectedUntil,
            ScriptLintReason.SluaUnexpectedEnd,
            ScriptLintReason.SluaRepeatClosedWithEnd(5),
            ScriptLintReason.SluaUnclosedBlock("if", "end"),
            ScriptLintReason.OpenPublicChannelListener,
            ScriptLintReason.FastTimerInterval("llSetTimerEvent", "0.1"),
            ScriptLintReason.FastSensorRepeatInterval("llSensorRepeat", "0.5"),
            ScriptLintReason.UnguardedListGrowth("gLog"),
            ScriptLintReason.TightSleepInLoop("llSleep"),
        )

        reasons.forEachIndexed { idx, reason ->
            val severity = if (idx % 2 == 0) ScriptLintSeverity.ERROR else ScriptLintSeverity.WARNING
            val diag = ScriptLintDiagnostic(
                line = idx + 1,
                column = idx + 2,
                severity = severity,
                reason = reason,
            )
            val formatted = formatScriptLintDiagnostic(deContext, diag)
            val expectedTag = if (severity == ScriptLintSeverity.ERROR) "FEHLER" else "WARNUNG"
            assertTrue(
                "Expected coordinate and German severity prefix for $reason, got: $formatted",
                formatted.startsWith("(${idx + 1}, ${idx + 2}) : $expectedTag : "),
            )
            assertFalse("Hardcoded ERROR leaked in: $formatted", formatted.contains(" : ERROR : "))
            assertFalse("Hardcoded WARNING leaked in: $formatted", formatted.contains(" : WARNING : "))
            assertFalse("Localized message should differ from English fallback for $reason", formatted == diag.formattedLine)
        }
    }

    @Test
    fun formatScriptLintDiagnosticUsesSingularAndPluralForWrongArgCount() {
        val enContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val deContext = germanContext()

        val singularDiag = ScriptLintDiagnostic(
            line = 4,
            column = 1,
            severity = ScriptLintSeverity.ERROR,
            reason = ScriptLintReason.WrongArgCount("llOwnerSay", 1, 0, "llOwnerSay(string msg)"),
        )
        val pluralDiag = ScriptLintDiagnostic(
            line = 5,
            column = 1,
            severity = ScriptLintSeverity.ERROR,
            reason = ScriptLintReason.WrongArgCount("llSay", 2, 1, "llSay(integer channel, string msg)"),
        )

        val enSingular = formatScriptLintDiagnostic(enContext, singularDiag)
        val enPlural = formatScriptLintDiagnostic(enContext, pluralDiag)
        assertTrue("Expected singular English form, got: $enSingular", enSingular.contains("expects 1 argument, got 0"))
        assertTrue("Expected plural English form, got: $enPlural", enPlural.contains("expects 2 arguments, got 1"))
        assertFalse("English singular must not embed '(s)': $enSingular", enSingular.contains("(s)"))

        val deSingular = formatScriptLintDiagnostic(deContext, singularDiag)
        val dePlural = formatScriptLintDiagnostic(deContext, pluralDiag)
        assertTrue("Expected singular German form, got: $deSingular", deSingular.contains("erwartet 1 Argument,"))
        assertTrue("Expected plural German form, got: $dePlural", dePlural.contains("erwartet 2 Argumente,"))
    }

    @Test
    fun myLandScreenRendersLocalizedTimeoutAndCustomErrorInGerman() {
        val deContext = germanContext()
        val expectedTimeout = deContext.getString(WorldToolsR.string.my_land_parcels_timeout_error)

        composeRule.setContent {
            CompositionLocalProvider(LocalContext provides deContext) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    MyLandScreenContent(
                        state = LandHoldingsState(
                            loading = false,
                            error = LandRequestError.TimedOut,
                        ),
                        onRefresh = {},
                        onTeleportToParcel = {},
                        onShowParcelOnMap = {},
                        onOpenGroupContribution = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_error"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_error").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText(expectedTimeout) and hasAnyAncestor(hasTestTag("my_land_parcels_error")),
        ).assertExists()
    }

    @Test
    fun groupLandAndMoneyTabRendersLocalizedTimeoutAcrossAllFourErrorBlocks() {
        val deContext = germanContext()
        val expectedTimeout = deContext.getString(SocialR.string.group_land_request_timeout_error)
        val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

        val subViews = listOf(
            GroupAccountingSubView.PLANNING to "group_accounting_planning_error",
            GroupAccountingSubView.DETAILS to "group_accounting_details_error",
            GroupAccountingSubView.SALES to "group_accounting_sales_error",
        )

        var activeSubView by mutableStateOf(GroupAccountingSubView.PLANNING)
        composeRule.setContent {
            CompositionLocalProvider(LocalContext provides deContext) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    GroupLandAndMoneyTab(
                        groupId = groupId,
                        personalContribution = 0,
                        totalContributed = 0,
                        parcelsState = GroupParcelsState(
                            groupId = groupId,
                            loading = false,
                            error = LandRequestError.TimedOut,
                        ),
                        accountingState = GroupAccountingState(
                            groupId = groupId,
                            summaryError = LandRequestError.TimedOut,
                            detailsError = LandRequestError.TimedOut,
                            transactionsError = LandRequestError.TimedOut,
                        ),
                        canViewAccounting = true,
                        activeSubView = activeSubView,
                        onSelectSubView = { activeSubView = it },
                        onSelectInterval = {},
                        onApplyContribution = { GroupContributionResult.Submitted },
                        onTeleportToParcel = {},
                        onRefreshParcels = {},
                        onRefreshAccounting = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("group_land_parcels_error").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText(expectedTimeout) and hasAnyAncestor(hasTestTag("group_land_parcels_error")),
        ).assertExists()

        for ((subView, errorTag) in subViews) {
            activeSubView = subView
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_land_and_money_tab").performScrollToKey("grp_land_accounting_card_$groupId")
            val _ = composeRule.onNodeWithTag(errorTag).assertIsDisplayed()
            val _ = composeRule.onNode(
                hasText(expectedTimeout) and hasAnyAncestor(hasTestTag(errorTag)),
            ).assertExists()
        }
    }

    @Test
    fun chatScreenLocalComposerLocalizesCalcErrorUsingContext() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val deContext = germanContext()
        val expectedDivByZero = deContext.getString(UiComponentsR.string.world_chat_error_calc_division_by_zero)
        val expectedError = deContext.getString(UiComponentsR.string.world_chat_error_invalid_expression, expectedDivByZero)

        app.host.chatDrafts.clear(ChatDraftKey.Local)

        composeRule.setContent {
            val registryOwner = requireNotNull(LocalActivityResultRegistryOwner.current)
            CompositionLocalProvider(
                LocalContext provides deContext,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ChatScreen(host = app.host)
                }
            }
        }

        composeRule.onNodeWithTag("chat_composer_input").performTextInput("/calc 1/0")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_composer_send").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNode(hasText(expectedError, substring = true)).assertIsDisplayed()
    }
}
