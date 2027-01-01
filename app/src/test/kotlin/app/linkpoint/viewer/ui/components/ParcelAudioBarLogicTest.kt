package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SleepTimerState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.CYBERPUNK_CHAMFER_CUT_SIZE
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.resolveChatComposerBarShape
import app.linkpoint.viewer.ui.resolveShellChromeElevation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelAudioBarLogicTest {

    @Test
    fun resolveStreamTitleFollowsNowPlayingThenStationThenHostThenFallback() {
        val fallback = "No parcel music stream configured"

        assertEquals(
            "DJ Luna - Midnight Synth",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(
                    activeMusicUrl = "https://radio.example.com:8000/live",
                    musicMeta = StreamMeta(
                        nowPlaying = "DJ Luna - Midnight Synth",
                        station = "Neon Radio",
                    ),
                ),
                fallback,
            ),
        )

        assertEquals(
            "Neon Radio",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(
                    activeMusicUrl = "https://radio.example.com:8000/live",
                    musicMeta = StreamMeta(station = "Neon Radio"),
                ),
                fallback,
            ),
        )

        assertEquals(
            "radio.example.com",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(
                    activeMusicUrl = "https://radio.example.com:8000/live",
                ),
                fallback,
            ),
        )

        assertEquals(
            "radio.baycity.example",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(
                    musicUrl = "https://radio.baycity.example/jazz.mp3",
                ),
                fallback,
            ),
        )

        assertEquals(
            "custom.baycity.example",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(
                    musicUrl = "https://radio.baycity.example/jazz.mp3",
                    customMusicUrl = "https://custom.baycity.example/stream.mp3",
                ),
                fallback,
            ),
        )

        assertEquals(
            "not a valid uri",
            ParcelAudioBarLogic.resolveStreamTitle(
                ParcelAudioState(activeMusicUrl = "not a valid uri"),
                fallback,
            ),
        )

        assertEquals(
            fallback,
            ParcelAudioBarLogic.resolveStreamTitle(ParcelAudioState(), fallback),
        )
    }

    @Test
    fun resolveStatusBadgeAndToneCoverAllStreamAndMuteStates() {
        val unmuted = AudioSettings(masterMuted = false, musicOn = true)
        val musicMuted = AudioSettings(masterMuted = false, musicOn = false)
        val masterMuted = AudioSettings(masterMuted = true, musicOn = true)

        assertEquals(
            ParcelAudioBadge.LIVE,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.PLAYING),
                unmuted,
            ),
        )
        assertEquals(StatusBadgeTone.POSITIVE, ParcelAudioBarLogic.resolveBadgeTone(ParcelAudioBadge.LIVE, false))

        assertEquals(
            ParcelAudioBadge.BUFFERING,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.PREPARING),
                unmuted,
            ),
        )
        assertEquals(StatusBadgeTone.PRIMARY, ParcelAudioBarLogic.resolveBadgeTone(ParcelAudioBadge.BUFFERING, false))

        assertEquals(
            ParcelAudioBadge.PAUSED,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.PAUSED),
                unmuted,
            ),
        )
        assertEquals(StatusBadgeTone.NEUTRAL, ParcelAudioBarLogic.resolveBadgeTone(ParcelAudioBadge.PAUSED, false))

        assertEquals(
            ParcelAudioBadge.PAUSED,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", meteredPaused = true),
                unmuted,
            ),
        )
        assertEquals(StatusBadgeTone.WARNING, ParcelAudioBarLogic.resolveBadgeTone(ParcelAudioBadge.PAUSED, true))

        assertEquals(
            ParcelAudioBadge.ERROR,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.ERROR),
                unmuted,
            ),
        )
        assertEquals(StatusBadgeTone.ERROR, ParcelAudioBarLogic.resolveBadgeTone(ParcelAudioBadge.ERROR, false))

        assertEquals(
            ParcelAudioBadge.STOPPED,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(music = StreamStatus.IDLE),
                unmuted,
            ),
        )
        assertEquals(
            ParcelAudioBadge.PAUSED,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.PLAYING),
                musicMuted,
            ),
        )
        assertEquals(
            ParcelAudioBadge.STOPPED,
            ParcelAudioBarLogic.resolveStatusBadge(
                ParcelAudioState(activeMusicUrl = null, music = StreamStatus.IDLE),
                masterMuted,
            ),
        )
    }

    @Test
    fun resolvePrimaryActionAndEnabledStateFollowPlaybackAndRecoveryRules() {
        val active = AudioSettings(masterMuted = false, musicOn = true)
        val muted = AudioSettings(masterMuted = false, musicOn = false)

        assertFalse(ParcelAudioBarLogic.isPrimaryActionEnabled(ParcelAudioState()))

        val configuredParcelOnly = ParcelAudioState(
            musicUrl = "https://radio.baycity.example/jazz.mp3",
            music = StreamStatus.IDLE,
        )
        assertTrue(ParcelAudioBarLogic.isPrimaryActionEnabled(configuredParcelOnly))
        assertEquals(ParcelAudioPrimaryAction.PLAY, ParcelAudioBarLogic.resolvePrimaryAction(configuredParcelOnly, active))

        val configuredCustomOnly = ParcelAudioState(
            customMusicUrl = "https://custom.baycity.example/stream.mp3",
            music = StreamStatus.PAUSED,
        )
        assertTrue(ParcelAudioBarLogic.isPrimaryActionEnabled(configuredCustomOnly))
        assertEquals(ParcelAudioPrimaryAction.PLAY, ParcelAudioBarLogic.resolvePrimaryAction(configuredCustomOnly, active))

        val playing = ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.PLAYING)
        assertTrue(ParcelAudioBarLogic.isPrimaryActionEnabled(playing))
        assertEquals(ParcelAudioPrimaryAction.PAUSE, ParcelAudioBarLogic.resolvePrimaryAction(playing, active))
        assertEquals(ParcelAudioPrimaryAction.PLAY, ParcelAudioBarLogic.resolvePrimaryAction(playing, muted))

        val error = ParcelAudioState(activeMusicUrl = "https://stream.test/live", music = StreamStatus.ERROR)
        assertTrue(ParcelAudioBarLogic.isPrimaryActionEnabled(error))
        assertEquals(ParcelAudioPrimaryAction.RETRY, ParcelAudioBarLogic.resolvePrimaryAction(error, active))

        val metered = ParcelAudioState(activeMusicUrl = "https://stream.test/live", meteredPaused = true)
        assertTrue(ParcelAudioBarLogic.isPrimaryActionEnabled(metered))
        assertEquals(ParcelAudioPrimaryAction.ALLOW_METERED, ParcelAudioBarLogic.resolvePrimaryAction(metered, active))
    }

    @Test
    fun shouldShowParcelAudioBarHidesWhenImeOpenOnConstrainedHeights() {
        val active = ParcelAudioState(
            activeMusicUrl = "https://stream.test/live",
            music = StreamStatus.PLAYING,
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 500.dp,
                audioState = active,
            ),
        )
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = true,
                availableHeightDp = 640.dp,
                audioState = active,
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = true,
                availableHeightDp = 720.dp,
                audioState = active,
            ),
        )
    }

    @Test
    fun shouldShowParcelAudioBarHidesWhenUnconfiguredAndShowsWhenConfiguredActiveOrError() {
        assertFalse(ParcelAudioBarLogic.hasConfiguredStream(ParcelAudioState()))
        assertFalse(ParcelAudioBarLogic.hasActiveOrErrorStream(ParcelAudioState()))
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(),
            ),
        )
        // Configured parcel or custom stream URL alone in IDLE/PAUSED does not mount the bar;
        // the bar appears only for active playback/buffering, metered pause, or stream error.
        assertTrue(
            ParcelAudioBarLogic.hasConfiguredStream(
                ParcelAudioState(musicUrl = "https://stream.test/parcel"),
            ),
        )
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(
                    musicUrl = "https://stream.test/parcel",
                    music = StreamStatus.IDLE,
                ),
            ),
        )
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(
                    musicUrl = "https://stream.test/parcel",
                    activeMusicUrl = "https://stream.test/parcel",
                    music = StreamStatus.IDLE,
                ),
            ),
        )
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(
                    customMusicUrl = "https://stream.test/custom",
                    activeMusicUrl = "https://stream.test/custom",
                    music = StreamStatus.PAUSED,
                ),
            ),
        )
        assertFalse(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = true,
                availableHeightDp = 640.dp,
                audioState = ParcelAudioState(
                    musicUrl = "https://stream.test/parcel",
                    music = StreamStatus.PLAYING,
                ),
            ),
        )
        // Active playback, buffering, error (music or media), or metered pause mounts the bar.
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(music = StreamStatus.PLAYING),
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(music = StreamStatus.PREPARING),
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(music = StreamStatus.ERROR),
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(mediaStatus = StreamStatus.ERROR),
            ),
        )
        assertTrue(
            ParcelAudioBarLogic.shouldShowParcelAudioBar(
                imeVisible = false,
                availableHeightDp = 900.dp,
                audioState = ParcelAudioState(meteredPaused = true),
            ),
        )
    }

    @Test
    fun volumePercentClampsAndRounds() {
        assertEquals(0, ParcelAudioBarLogic.volumePercent(-0.2f))
        assertEquals(60, ParcelAudioBarLogic.volumePercent(0.6f))
        assertEquals(100, ParcelAudioBarLogic.volumePercent(1.4f))
    }

    @Test
    fun frostedSurfaceMeetsWcagAaTitleIconAndRimContrastAcrossAllCanonicalPalettes() {
        val pack = LayoutPacks.LIQUID_GLASS
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val highlight = if (extra.isLight) cs.surfaceContainerLowest else extra.specularHighlight
            val spec = resolveParcelAudioBarFrostedSurface(
                colorScheme = cs,
                look = look,
                highlight = highlight,
                isLight = extra.isLight,
            )
            assertEquals(
                "${palette.key}: pre-overlaid tint must equal effectiveTint",
                spec.surface.tint,
                spec.surface.effectiveTint,
            )
            for (bg in spec.surface.compositeEnvelope) {
                assertTrue(
                    "${palette.key}: title contrast < 4.5:1",
                    ColorContrast.contrastRatio(spec.titleColor, bg) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "${palette.key}: secondaryIcon contrast < 4.5:1",
                    ColorContrast.contrastRatio(spec.secondaryIconColor, bg) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "${palette.key}: liveIcon contrast < 4.5:1",
                    ColorContrast.contrastRatio(spec.liveIconColor, bg) >= ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "${palette.key}: rimBorder contrast < 3.0:1",
                    ColorContrast.contrastRatio(spec.surface.rimBorderColor, bg) >= ColorContrast.WCAG_AA_CHROME,
                )
            }
        }
    }

    @Test
    fun surfaceBorderFallbackCoversFrostedPacksHighContrastTacticalAndFlatPacks() {
        val palette = Palettes.ALL.first()
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
        )
        for (pack in frostedPacks) {
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(pack))
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val standardLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = false,
            )
            val highContrastLook = LookResolver.resolve(
                layout = pack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )

            for (floatingOverlay in listOf(false, true)) {
                assertNull(
                    "${pack.key} (floating=$floatingOverlay): active frosted shader must suppress outer surface border",
                    resolveParcelAudioBarSurfaceBorder(
                        look = standardLook,
                        layout = pack,
                        floatingOverlay = floatingOverlay,
                        frostedActive = true,
                    ),
                )

                val glassOffBorder = resolveParcelAudioBarSurfaceBorder(
                    look = standardLook,
                    layout = pack,
                    floatingOverlay = floatingOverlay,
                    frostedActive = false,
                )
                assertNotNull("${pack.key} (floating=$floatingOverlay): glass-off fallback must restore border", glassOffBorder)
                assertTrue(
                    "${pack.key} (floating=$floatingOverlay): glass-off border must be >= 1.dp",
                    requireNotNull(glassOffBorder).width >= 1.dp,
                )

                val hcBorder = resolveParcelAudioBarSurfaceBorder(
                    look = highContrastLook,
                    layout = pack,
                    floatingOverlay = floatingOverlay,
                    frostedActive = false,
                )
                assertNotNull("${pack.key} (floating=$floatingOverlay): High Contrast fallback must restore border", hcBorder)
                assertTrue(
                    "${pack.key} (floating=$floatingOverlay): High Contrast border must be >= 2.dp",
                    requireNotNull(hcBorder).width >= 2.dp,
                )
            }

            // Opaque tonal elevation fallback matches resolveShellChromeElevation when glass is disabled
            assertEquals(
                "${pack.key}: active frosted glass suppresses tonal elevation",
                0.dp,
                resolveShellChromeElevation(
                    shadowPolicy = standardLook.shadowPolicy,
                    cardElevation = standardLook.cardTonalElevation,
                    surfaceTreatment = standardLook.surfaceTreatment,
                    glassEnabled = true,
                ),
            )
            assertEquals(
                "${pack.key}: glass-off opaque fallback restores cardTonalElevation for elevated packs",
                standardLook.cardTonalElevation,
                resolveShellChromeElevation(
                    shadowPolicy = standardLook.shadowPolicy,
                    cardElevation = standardLook.cardTonalElevation,
                    surfaceTreatment = standardLook.surfaceTreatment,
                    glassEnabled = false,
                ),
            )
        }

        // Frame-owned tactical packs and retro/sharp bevel packs must return null to prevent double borders
        for (pack in listOf(LayoutPacks.STARGATE, LayoutPacks.RULE_RAIL, LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(layout = pack, colorScheme = cs, extra = extra)
            val hcLook = LookResolver.resolve(layout = pack, colorScheme = cs, extra = extra, highContrast = true)
            for (floatingOverlay in listOf(false, true)) {
                assertNull(
                    "${pack.key} (floating=$floatingOverlay): frame-owned or bevel pack must omit surface border",
                    resolveParcelAudioBarSurfaceBorder(look, pack, floatingOverlay, frostedActive = false),
                )
                assertNull(
                    "${pack.key} HC (floating=$floatingOverlay): frame-owned or bevel pack must omit surface border",
                    resolveParcelAudioBarSurfaceBorder(hcLook, pack, floatingOverlay, frostedActive = false),
                )
            }
        }

        // CardStyle.FLAT (METRO) keeps docked border null while restoring viewportOverlayBorder when floating
        val metroPack = LayoutPacks.METRO
        val metroCs = buildLinkpointColorScheme(palette, metroPack)
        val metroExtra = buildLinkpointExtraColors(palette, metroPack, metroCs)
        val metroLook = LookResolver.resolve(layout = metroPack, colorScheme = metroCs, extra = metroExtra)
        val metroHcLook = LookResolver.resolve(layout = metroPack, colorScheme = metroCs, extra = metroExtra, highContrast = true)
        assertNull(resolveParcelAudioBarSurfaceBorder(metroLook, metroPack, floatingOverlay = false, frostedActive = false))
        assertEquals(
            1.dp,
            resolveParcelAudioBarSurfaceBorder(metroLook, metroPack, floatingOverlay = true, frostedActive = false)?.width,
        )
        assertEquals(
            2.dp,
            resolveParcelAudioBarSurfaceBorder(metroHcLook, metroPack, floatingOverlay = true, frostedActive = false)?.width,
        )
    }

    @Test
    fun bottomDividerSuppressedOnlyForRoundedFloatingPill() {
        val palette = Palettes.ALL.first()
        fun resolveBorderPresent(
            pack: LayoutPack,
            floatingOverlay: Boolean,
            frostedActive: Boolean,
            highContrast: Boolean = false,
        ): Boolean {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(layout = pack, colorScheme = cs, extra = extra, highContrast = highContrast)
            return resolveParcelAudioBarSurfaceBorder(
                look = look,
                layout = pack,
                floatingOverlay = floatingOverlay,
                frostedActive = frostedActive,
            ) != null
        }

        val liquidGlassFloatingRadius = resolveParcelAudioBarCornerRadius(
            floatingOverlay = true,
            layout = LayoutPacks.LIQUID_GLASS,
        )
        assertTrue(liquidGlassFloatingRadius > 0.dp)
        assertFalse(
            shouldShowParcelAudioBarBottomDivider(
                floatingOverlay = true,
                barCornerRadius = liquidGlassFloatingRadius,
                hasSurfaceBorder = resolveBorderPresent(LayoutPacks.LIQUID_GLASS, floatingOverlay = true, frostedActive = true),
            ),
        )

        val liquidGlassDockedRadius = resolveParcelAudioBarCornerRadius(
            floatingOverlay = false,
            layout = LayoutPacks.LIQUID_GLASS,
        )
        assertEquals(0.dp, liquidGlassDockedRadius)
        assertTrue(
            shouldShowParcelAudioBarBottomDivider(
                floatingOverlay = false,
                barCornerRadius = liquidGlassDockedRadius,
                hasSurfaceBorder = resolveBorderPresent(LayoutPacks.LIQUID_GLASS, floatingOverlay = false, frostedActive = true),
            ),
        )
        assertFalse(
            "Docked LIQUID_GLASS with non-null surface border (e.g. High Contrast) must suppress bottom divider",
            shouldShowParcelAudioBarBottomDivider(
                floatingOverlay = false,
                barCornerRadius = liquidGlassDockedRadius,
                hasSurfaceBorder = resolveBorderPresent(
                    LayoutPacks.LIQUID_GLASS,
                    floatingOverlay = false,
                    frostedActive = false,
                    highContrast = true,
                ),
            ),
        )

        val orbitalFloatingRadius = resolveParcelAudioBarCornerRadius(
            floatingOverlay = true,
            layout = LayoutPacks.ORBITAL,
        )
        assertEquals(LayoutPacks.ORBITAL.cornerLarge, orbitalFloatingRadius)
        assertEquals(26.dp, orbitalFloatingRadius)
        assertFalse(
            shouldShowParcelAudioBarBottomDivider(
                floatingOverlay = true,
                barCornerRadius = orbitalFloatingRadius,
                frameOwnsOuterBorder = LookResolver.toolPanelChromeFor(LayoutPacks.ORBITAL).frameOwnsOuterBorder,
                hasSurfaceBorder = resolveBorderPresent(LayoutPacks.ORBITAL, floatingOverlay = true, frostedActive = false),
            ),
        )

        val orbitalDockedRadius = resolveParcelAudioBarCornerRadius(
            floatingOverlay = false,
            layout = LayoutPacks.ORBITAL,
        )
        assertEquals(0.dp, orbitalDockedRadius)
        assertFalse(
            "Docked ORBITAL draws a four-sided surface border so it must suppress the bottom divider",
            shouldShowParcelAudioBarBottomDivider(
                floatingOverlay = false,
                barCornerRadius = orbitalDockedRadius,
                frameOwnsOuterBorder = LookResolver.toolPanelChromeFor(LayoutPacks.ORBITAL).frameOwnsOuterBorder,
                hasSurfaceBorder = resolveBorderPresent(LayoutPacks.ORBITAL, floatingOverlay = false, frostedActive = false),
            ),
        )

        // Terminal (NavChrome.BOTTOM_TERMINAL, CardStyle.BOX) draws a four-sided wireframe border in
        // docked and floating modes across standard and High Contrast, so it must suppress the divider.
        val terminalFrameOwnsOuterBorder = LookResolver.toolPanelChromeFor(LayoutPacks.TERMINAL).frameOwnsOuterBorder
        assertFalse(terminalFrameOwnsOuterBorder)
        for (floating in listOf(false, true)) {
            val radius = resolveParcelAudioBarCornerRadius(
                floatingOverlay = floating,
                layout = LayoutPacks.TERMINAL,
            )
            assertEquals(0.dp, radius)
            for (highContrast in listOf(false, true)) {
                val hasSurfaceBorder = resolveBorderPresent(
                    LayoutPacks.TERMINAL,
                    floatingOverlay = floating,
                    frostedActive = false,
                    highContrast = highContrast,
                )
                assertTrue(
                    "TERMINAL (floating=$floating, highContrast=$highContrast) must keep a four-sided surface border",
                    hasSurfaceBorder,
                )
                assertFalse(
                    "TERMINAL (floating=$floating, highContrast=$highContrast) must suppress bottom divider when surfaceBorder is present",
                    shouldShowParcelAudioBarBottomDivider(
                        floatingOverlay = floating,
                        barCornerRadius = radius,
                        frameOwnsOuterBorder = terminalFrameOwnsOuterBorder,
                        hasSurfaceBorder = hasSurfaceBorder,
                    ),
                )
            }
        }

        // Borderless docked bars (METRO CardStyle.FLAT, DEFAULT CardStyle.TONAL standard) keep the bottom divider.
        for (borderlessPack in listOf(LayoutPacks.METRO, LayoutPacks.DEFAULT)) {
            val hasSurfaceBorder = resolveBorderPresent(
                borderlessPack,
                floatingOverlay = false,
                frostedActive = false,
                highContrast = false,
            )
            assertFalse("${borderlessPack.key} docked standard must have null surfaceBorder", hasSurfaceBorder)
            assertTrue(
                "${borderlessPack.key} borderless docked bar must keep bottom divider",
                shouldShowParcelAudioBarBottomDivider(
                    floatingOverlay = false,
                    barCornerRadius = resolveParcelAudioBarCornerRadius(floatingOverlay = false, layout = borderlessPack),
                    frameOwnsOuterBorder = LookResolver.toolPanelChromeFor(borderlessPack).frameOwnsOuterBorder,
                    hasSurfaceBorder = hasSurfaceBorder,
                ),
            )
        }

        for (frameOwnedPack in listOf(LayoutPacks.RULE_RAIL, LayoutPacks.STARGATE)) {
            val frameOwnsOuterBorder = LookResolver.toolPanelChromeFor(frameOwnedPack).frameOwnsOuterBorder
            assertTrue("${frameOwnedPack.key} must own outer border", frameOwnsOuterBorder)
            for (floating in listOf(false, true)) {
                val radius = resolveParcelAudioBarCornerRadius(
                    floatingOverlay = floating,
                    layout = frameOwnedPack,
                )
                assertFalse(
                    "${frameOwnedPack.key} (floating=$floating) must suppress bottom divider when frameOwnsOuterBorder is true",
                    shouldShowParcelAudioBarBottomDivider(
                        floatingOverlay = floating,
                        barCornerRadius = radius,
                        frameOwnsOuterBorder = frameOwnsOuterBorder,
                        hasSurfaceBorder = false,
                    ),
                )
            }
        }
    }

    @Test
    fun parcelAudioBarHorizontalPaddingClearsCapsuleEndcapsOnlyWhenFloatingRounded() {
        val basePadding = 9.dp
        val minRowHeight = 48.dp
        val verticalPadding = 5.dp
        val expectedInset = LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = minRowHeight + verticalPadding * 2,
            verticalPadding = verticalPadding,
        )
        assertTrue("Capsule endcap inset ($expectedInset) must exceed base padding ($basePadding)", expectedInset > basePadding)

        assertEquals(
            expectedInset,
            resolveParcelAudioBarHorizontalPadding(
                baseHorizontalPadding = basePadding,
                floatingOverlay = true,
                barCornerRadius = LayoutPacks.ORBITAL.cornerLarge,
                minRowHeight = minRowHeight,
                verticalPadding = verticalPadding,
            ),
        )
        assertEquals(
            basePadding,
            resolveParcelAudioBarHorizontalPadding(
                baseHorizontalPadding = basePadding,
                floatingOverlay = false,
                barCornerRadius = LayoutPacks.ORBITAL.cornerLarge,
                minRowHeight = minRowHeight,
                verticalPadding = verticalPadding,
            ),
        )
        assertEquals(
            basePadding,
            resolveParcelAudioBarHorizontalPadding(
                baseHorizontalPadding = basePadding,
                floatingOverlay = true,
                barCornerRadius = 0.dp,
                minRowHeight = minRowHeight,
                verticalPadding = verticalPadding,
            ),
        )
    }

    @Test
    fun parcelAudioBarShapeUsesCutCornerForStargateRoundedForFloatingCapsuleChromeAndRectangleOtherwise() {
        val stargateChamfer = LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp)
        for (floatingOverlay in listOf(false, true)) {
            val stargateRadius = resolveParcelAudioBarCornerRadius(
                floatingOverlay = floatingOverlay,
                layout = LayoutPacks.STARGATE,
            )
            assertEquals(0.dp, stargateRadius)
            assertEquals(
                "Stargate (floating=$floatingOverlay) must resolve CutCornerShape matching chamferSize",
                CutCornerShape(stargateChamfer),
                resolveParcelAudioBarShape(
                    barCornerRadius = stargateRadius,
                    layout = LayoutPacks.STARGATE,
                    chamferSize = stargateChamfer,
                ),
            )
        }

        for (capsulePack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.ORBITAL)) {
            val floatingRadius = resolveParcelAudioBarCornerRadius(
                floatingOverlay = true,
                layout = capsulePack,
            )
            assertEquals(capsulePack.cornerLarge, floatingRadius)
            assertEquals(
                RoundedCornerShape(floatingRadius),
                resolveParcelAudioBarShape(
                    barCornerRadius = floatingRadius,
                    layout = capsulePack,
                    chamferSize = capsulePack.cornerSmall.coerceAtLeast(4.dp),
                ),
            )

            assertEquals(
                RectangleShape,
                resolveParcelAudioBarShape(
                    barCornerRadius = resolveParcelAudioBarCornerRadius(
                        floatingOverlay = false,
                        layout = capsulePack,
                    ),
                    layout = capsulePack,
                    chamferSize = capsulePack.cornerSmall.coerceAtLeast(4.dp),
                ),
            )
        }

        val cyberpunkChamfer = LayoutPacks.CYBERPUNK.cornerSmall.coerceAtLeast(4.dp)
        for (floatingOverlay in listOf(false, true)) {
            val cyberpunkRadius = resolveParcelAudioBarCornerRadius(
                floatingOverlay = floatingOverlay,
                layout = LayoutPacks.CYBERPUNK,
            )
            assertEquals(0.dp, cyberpunkRadius)
            assertEquals(
                "Cyberpunk (floating=$floatingOverlay) must resolve 8dp asymmetric chamfer shape",
                cyberpunkChamferShape(CYBERPUNK_CHAMFER_CUT_SIZE),
                resolveParcelAudioBarShape(
                    barCornerRadius = cyberpunkRadius,
                    layout = LayoutPacks.CYBERPUNK,
                    chamferSize = cyberpunkChamfer,
                ),
            )
        }

        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.PIP_BOY,
            LayoutPacks.METRO,
        )) {
            val chamferSize = pack.cornerSmall.coerceAtLeast(4.dp)
            for (floatingOverlay in listOf(false, true)) {
                assertEquals(
                    "${pack.key} (floating=$floatingOverlay) must remain RectangleShape",
                    RectangleShape,
                    resolveParcelAudioBarShape(
                        barCornerRadius = resolveParcelAudioBarCornerRadius(
                            floatingOverlay = floatingOverlay,
                            layout = pack,
                        ),
                        layout = pack,
                        chamferSize = chamferSize,
                    ),
                )
            }
        }
    }

    @Test
    fun chatComposerBarShapeUsesCutCornerForStargateAndCyberpunkTacticalFrames() {
        val stargateChamfer = LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp)
        assertEquals(
            CutCornerShape(stargateChamfer),
            resolveChatComposerBarShape(
                surfaceCornerFrame = SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
                chamferSize = stargateChamfer,
            ),
        )
        assertEquals(
            cyberpunkChamferShape(CYBERPUNK_CHAMFER_CUT_SIZE),
            resolveChatComposerBarShape(
                surfaceCornerFrame = SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
                chamferSize = stargateChamfer,
            ),
        )

        for (frame in SurfaceCornerFrame.entries.filter {
            it != SurfaceCornerFrame.STARGATE_TACTICAL_FRAME &&
                it != SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS
        }) {
            assertEquals(
                "Expected $frame to resolve RectangleShape",
                RectangleShape,
                resolveChatComposerBarShape(
                    surfaceCornerFrame = frame,
                    chamferSize = stargateChamfer,
                ),
            )
        }
    }

    @Test
    fun resolveLayoutPolicyDrivesCompactModeFromContainerWidthAndFontScale() {
        val standardHorizontalPadding = 9.dp
        val standardItemSpacing = 7.5.dp
        val minTouchTarget = 48.dp
        val inactiveTimer = SleepTimerState()

        for (widthDp in listOf(336.dp, 360.dp, 393.dp, 411.dp)) {
            for (fontScale in listOf(1.0f, 1.3f)) {
                val policy = ParcelAudioBarLogic.resolveLayoutPolicy(
                    containerWidthDp = widthDp,
                    effectiveFontScale = fontScale,
                    horizontalPadding = standardHorizontalPadding,
                    itemSpacing = standardItemSpacing,
                    minTouchTarget = minTouchTarget,
                    badgeLabel = "LIVE",
                    sleepTimerState = inactiveTimer,
                )
                assertTrue(
                    "Expected compact=true for width=$widthDp at fontScale=$fontScale",
                    policy.compact,
                )
            }
        }

        // Wide container stays non-compact at 1.0x and switches to compact when fontScale > 1.3f
        val wideNormal = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 600.dp,
            effectiveFontScale = 1.0f,
            horizontalPadding = standardHorizontalPadding,
            itemSpacing = standardItemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = inactiveTimer,
        )
        assertFalse(wideNormal.compact)
        assertTrue(wideNormal.showInlineBadge)

        val wideLargeFont = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 600.dp,
            effectiveFontScale = 1.35f,
            horizontalPadding = standardHorizontalPadding,
            itemSpacing = standardItemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = inactiveTimer,
        )
        assertTrue(wideLargeFont.compact)
        assertTrue(wideLargeFont.showInlineBadge)
    }

    @Test
    fun resolveLayoutPolicyDefersInlineBadgeWhenCompactTitleBudgetDropsBelow72Dp() {
        val floatingCapsulePadding = resolveParcelAudioBarHorizontalPadding(
            baseHorizontalPadding = 9.dp,
            floatingOverlay = true,
            barCornerRadius = LayoutPacks.LIQUID_GLASS.cornerLarge,
            minRowHeight = 48.dp,
            verticalPadding = 5.dp,
        )
        val itemSpacing = 7.5.dp
        val minTouchTarget = 48.dp
        val activeTimer = SleepTimerState(
            isActive = true,
            remainingMs = 30 * 60_000L,
            totalDurationMs = 30 * 60_000L,
            fadeDurationMs = 30_000L,
        )

        // 336dp floating Liquid Glass at 1.3x with BUFFERING or active timer defers inline badge
        val floatingBuffering = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 336.dp,
            effectiveFontScale = 1.3f,
            horizontalPadding = floatingCapsulePadding,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "BUFFERING",
            sleepTimerState = SleepTimerState(),
        )
        assertTrue(floatingBuffering.compact)
        assertFalse(floatingBuffering.showInlineBadge)

        val floatingActiveTimer = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 336.dp,
            effectiveFontScale = 1.3f,
            horizontalPadding = floatingCapsulePadding,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = activeTimer,
        )
        assertTrue(floatingActiveTimer.compact)
        assertFalse(floatingActiveTimer.showInlineBadge)

        // 360dp docked at 1.0x with LIVE and inactive timer retains inline badge
        val dockedLive = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 360.dp,
            effectiveFontScale = 1.0f,
            horizontalPadding = 9.dp,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = SleepTimerState(),
        )
        assertTrue(dockedLive.compact)
        assertTrue(dockedLive.showInlineBadge)

        // Unbounded width and explicit compactOverride behave deterministically
        val unbounded = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = Dp.Infinity,
            effectiveFontScale = 1.0f,
            horizontalPadding = 9.dp,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = SleepTimerState(),
        )
        assertFalse(unbounded.compact)
        assertTrue(unbounded.showInlineBadge)

        val forcedNonCompact = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 336.dp,
            effectiveFontScale = 1.3f,
            horizontalPadding = floatingCapsulePadding,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "BUFFERING",
            sleepTimerState = activeTimer,
            compactOverride = false,
        )
        assertFalse(forcedNonCompact.compact)
        assertTrue(forcedNonCompact.showInlineBadge)

        val forcedCompact = ParcelAudioBarLogic.resolveLayoutPolicy(
            containerWidthDp = 600.dp,
            effectiveFontScale = 1.0f,
            horizontalPadding = 9.dp,
            itemSpacing = itemSpacing,
            minTouchTarget = minTouchTarget,
            badgeLabel = "LIVE",
            sleepTimerState = SleepTimerState(),
            compactOverride = true,
        )
        assertTrue(forcedCompact.compact)
        assertTrue(forcedCompact.showInlineBadge)
    }

    @Test
    fun parcelAudioBarChromeShadowElevation_restoresArtDecoWhilePreservingFlatTonalFrostedAndHighContrastInvariants() {
        val palette = Palettes.byKey("deco")

        // Art Deco (RULE_RAIL): inline cards stay flat (0dp), while opaque chrome bar casts a non-zero drop shadow.
        val ruleCs = buildLinkpointColorScheme(palette, LayoutPacks.RULE_RAIL)
        val ruleExtra = buildLinkpointExtraColors(palette, LayoutPacks.RULE_RAIL, ruleCs)
        val ruleLook = LookResolver.resolve(LayoutPacks.RULE_RAIL, ruleCs, ruleExtra)
        assertEquals(0.dp, ruleLook.cardElevation)
        assertTrue(ruleLook.chromeShadowElevation > 0.dp)
        assertEquals(
            ruleLook.chromeShadowElevation,
            resolveShellChromeElevation(
                shadowPolicy = ruleLook.shadowPolicy,
                cardElevation = ruleLook.chromeShadowElevation,
                surfaceTreatment = ruleLook.surfaceTreatment,
                glassEnabled = true,
            ),
        )

        // Flat overlay packs (TERMINAL, SWISS) remain at 0dp.
        for (flatPack in listOf(LayoutPacks.TERMINAL, LayoutPacks.SWISS)) {
            val cs = buildLinkpointColorScheme(palette, flatPack)
            val extra = buildLinkpointExtraColors(palette, flatPack, cs)
            val look = LookResolver.resolve(flatPack, cs, extra)
            assertEquals(
                "${flatPack.key} ParcelAudioBar chrome shadow must stay 0.dp",
                0.dp,
                resolveShellChromeElevation(
                    shadowPolicy = look.shadowPolicy,
                    cardElevation = look.chromeShadowElevation,
                    surfaceTreatment = look.surfaceTreatment,
                    glassEnabled = false,
                ),
            )
        }

        // M3_EXPRESSIVE keeps 0dp tonal elevation and positive drop shadow.
        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, m3Cs)
        val m3Look = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, m3Cs, m3Extra)
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = m3Look.shadowPolicy,
                cardElevation = m3Look.cardTonalElevation,
                surfaceTreatment = m3Look.surfaceTreatment,
                glassEnabled = true,
            ),
        )
        assertTrue(
            resolveShellChromeElevation(
                shadowPolicy = m3Look.shadowPolicy,
                cardElevation = m3Look.chromeShadowElevation,
                surfaceTreatment = m3Look.surfaceTreatment,
                glassEnabled = true,
            ) > 0.dp,
        )

        // High-contrast SKEUOMORPH keeps 0dp elevation.
        val skeuoCs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH, skeuoCs)
        val skeuoHcLook = LookResolver.resolve(LayoutPacks.SKEUOMORPH, skeuoCs, skeuoExtra, highContrast = true)
        assertEquals(
            0.dp,
            resolveShellChromeElevation(
                shadowPolicy = skeuoHcLook.shadowPolicy,
                cardElevation = skeuoHcLook.chromeShadowElevation,
                surfaceTreatment = skeuoHcLook.surfaceTreatment,
                glassEnabled = false,
            ),
        )
    }
}
