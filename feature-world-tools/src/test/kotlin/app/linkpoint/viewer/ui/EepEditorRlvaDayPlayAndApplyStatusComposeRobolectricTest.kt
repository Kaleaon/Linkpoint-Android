package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying RLVa `@setenv=n` handling in [EepEditorDialog]:
 * 1. `eep_day_play_pause` is disabled when `envLockedByRlva` is true and enabled when unlocked.
 * 2. Active day cycle playback stops immediately when `@setenv=n` arrives mid-playback without
 *    emitting repeated [SessionNoticeReason.RlvaEnvironmentRestricted] notices.
 * 3. Blocked grid apply preserves dirty state (`baselineDraft`), resets `working`, and displays
 *    `eep_editor_error` instead of `eep_editor_status`.
 * 4. Blocked revert preserves dirty state (`draft` and `baselineDraft`) and displays
 *    `eep_editor_error` instead of `eep_editor_status`.
 */
@RunWith(RobolectricTestRunner::class)
class EepEditorRlvaDayPlayAndApplyStatusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    private val testParcel = ParcelInfo(
        localId = 42,
        name = "Test Parcel",
        description = "",
        areaSqm = 512,
        ownerId = null,
        maxPrims = 100,
        totalPrims = 10,
        musicUrl = "",
        mediaUrl = "",
    )

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                when (name) {
                    "social_info_notice_env_restricted_rlva" -> FeatureWorldToolsR.string.phototools_action_locked_rlva

                    else -> {
                        val id = app.resources.getIdentifier(name, "string", app.packageName)
                        if (id != 0) id else FeatureWorldToolsR.string.world_eep_editor_eep_environment_studio
                    }
                }
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("eep_rlva_day_play_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setRlvaEnvLocked(host: ViewerHost, sourceId: UUID, locked: Boolean) {
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(sourceId, "EnvLock", if (locked) "@setenv=n" else "@setenv=y")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    private fun mountEditor(host: ViewerHost, heightDp: Int = 560) {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp.dp),
                ) {
                    EepEditorDialog(
                        host = host,
                        onDismiss = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun dayPlayPauseButtonIsDisabledUnderRlvaLockAndReEnabledOnUnlock() {
        val host = createHost()
        val lockSource = UUID.randomUUID()
        setRlvaEnvLocked(host, lockSource, locked = true)

        mountEditor(host)

        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_day_play_pause")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = false)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_day_play_pause")
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun midPlayRlvaLockHaltsDayCyclePlaybackWithoutRepeatedErrorNotices() {
        val host = createHost()
        val lockSource = UUID.randomUUID()
        val notices = mutableListOf<ViewerNotice>()

        mountEditor(host)

        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        composeRule.waitForIdle()

        // Start playback while unlocked.
        val _ = composeRule.onNodeWithTag("eep_day_play_pause")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        runBlocking {
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                host.session.notices.collect { notices += it }
            }
            try {
                // Lock environment mid-playback and advance clock across multiple 80ms ticks.
                composeRule.runOnIdle {
                    setRlvaEnvLocked(host, lockSource, locked = true)
                }
                composeRule.mainClock.advanceTimeBy(400L)
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("eep_day_play_pause").assertIsNotEnabled()
                val rlvaErrorCount = notices.count {
                    (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaEnvironmentRestricted
                }
                assertEquals(
                    "Mid-play RLVa lock must stop playback immediately without spamming error notices: $notices",
                    0,
                    rlvaErrorCount,
                )
            } finally {
                collector.cancel()
            }
        }
    }

    @Test
    fun blockedGridApplyPreservesDirtyStateResetsWorkingAndShowsErrorBanner() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost()
        val lockSource = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_parcel", testParcel)

        mountEditor(host)

        // Make the draft dirty while unlocked so baselineDraft != draft.
        val _ = composeRule.onNodeWithTag("eep_sun_az")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(120f) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()

        // Open Apply confirmation dialog, then activate @setenv=n before confirming.
        val _ = composeRule.onNodeWithTag("eep_apply_primary").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = true)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_confirm_apply").performClick()
        composeRule.waitForIdle()

        // Dirty state must be preserved, working must reset, status must stay absent, error banner shown.
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_apply_primary").assertIsEnabled()
        composeRule.onNodeWithTag("eep_editor_status").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("eep_editor_error")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(FeatureWorldToolsR.string.phototools_action_locked_rlva))
    }

    @Test
    fun blockedRevertPreservesDirtyStateAndShowsErrorBanner() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost()
        val lockSource = UUID.randomUUID()

        mountEditor(host)

        // Make the draft dirty while unlocked so baselineDraft != draft.
        val _ = composeRule.onNodeWithTag("eep_sun_az")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(210f) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()

        // Activate @setenv=n and click Revert in the footer overflow menu.
        composeRule.runOnIdle {
            setRlvaEnvLocked(host, lockSource, locked = true)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_revert_local").performClick()
        composeRule.waitForIdle()

        // Dirty state must be preserved, status must stay absent, error banner shown.
        val _ = composeRule.onNodeWithTag("eep_unsaved_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("eep_editor_status").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("eep_editor_error")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(FeatureWorldToolsR.string.phototools_action_locked_rlva))
    }

    @Test
    fun dayCycleTrackFill_flattensToOpaqueColorUnderFlatWireframeChromeAndPreservesGradientOtherwise() {
        val standardCs = buildLinkpointColorScheme(Palettes.ALL.first(), LayoutPacks.DEFAULT)
        val standardTrack = resolveEepDayCycleTrackFill(
            colorScheme = standardCs,
            useFlatWireframeChrome = false,
        )
        assertNull(standardTrack.flatFillColor)
        assertEquals(
            listOf(
                standardCs.surfaceContainerLowest,
                standardCs.surfaceContainerHighest,
                standardCs.surfaceContainerLowest,
            ),
            standardTrack.gradientStops,
        )

        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val flatTrack = resolveEepDayCycleTrackFill(
                colorScheme = cs,
                useFlatWireframeChrome = true,
            )
            val expectedOpaque = cs.surfaceContainerLowest.copy(alpha = 1f)
            val fill = flatTrack.flatFillColor
            if (fill == null || fill.alpha != 1f || fill != expectedOpaque) {
                failures += "${palette.key}: expected opaque flat track fill $expectedOpaque, got $fill"
                continue
            }
            if (flatTrack.gradientStops != listOf(expectedOpaque, expectedOpaque)) {
                failures += "${palette.key}: expected flat gradientStops"
            }
            val playheadContrast = ColorContrast.contrastRatio(cs.primary, fill)
            if (playheadContrast < ColorContrast.WCAG_AA_CHROME) {
                failures += "${palette.key}: playhead cs.primary contrast $playheadContrast < ${ColorContrast.WCAG_AA_CHROME}"
            }
        }
        assertTrue(
            "Brutalist EEP day-cycle track fill failures:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun dayCycleTimelineCard_rendersUnderBrutalistLayoutPack() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                EepDayCycleTimelineCard(
                    draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0),
                    isPlaying = false,
                    working = false,
                    envLockedByRlva = false,
                    onTogglePlay = {},
                    onScrub = {},
                    onSelectKeyframe = {},
                    onMoveKeyframe = { _, _ -> },
                    onAddKeyframe = {},
                    onLoadAssetToKeyframe = {},
                    onDeleteKeyframe = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("eep_day_timeline").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_timeline_track").assertIsDisplayed()
    }
}
