package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.viewer.resolveAppLocaleCatalogFile
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LiveListOrderStabilizer
import app.linkpoint.viewer.ui.crystal.CrystalLoaderDefaults
import app.linkpoint.viewer.ui.crystal.LinkpointCrystalDefaults
import app.linkpoint.viewer.ui.logo.LinkpointLogoSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionAndFrozenListAccessibilityTest {

    private data class NearbyRow(val id: Int, val name: String, val distanceMeters: Float)

    @Test
    fun reducedMotionCombinesSystemAnimatorScaleAndInAppPreference() {
        assertFalse(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = 1f, inAppReduceMotion = false))
        assertFalse(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = 0.5f, inAppReduceMotion = false))
        assertTrue(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = 0f, inAppReduceMotion = false))
        assertTrue(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = -0.5f, inAppReduceMotion = false))
        assertTrue(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = 1f, inAppReduceMotion = true))
        assertTrue(AccessibleControlsDefaults.isReducedMotionActive(animatorDurationScale = 0f, inAppReduceMotion = true))
    }

    @Test
    fun boundedDecorativeAnimationDurationsStayUnderWcagFiveSecondLimit() {
        assertTrue(
            "LinkpointLogo bounded duration must be > 0 and <= 4500 ms",
            LinkpointLogoSpec.BOUNDED_DURATION_MS in 1..4_500,
        )
        assertTrue(
            "CrystalLoader bounded duration must be > 0 and <= 4500 ms",
            CrystalLoaderDefaults.BOUNDED_DURATION_MS in 1..4_500,
        )
        assertTrue(
            "LinkpointCrystal bounded duration must be > 0 and <= 4500 ms",
            LinkpointCrystalDefaults.BOUNDED_DURATION_MS in 1..4_500,
        )
    }

    @Test
    fun liveListOrderStabilizerLocksOrderUpdatesPayloadsAndAppendsNewcomers() {
        val stabilizer = LiveListOrderStabilizer<Int>()

        // Initial unfrozen render records live order [1, 2, 3].
        val initial = listOf(
            NearbyRow(1, "Alpha", 5f),
            NearbyRow(2, "Beta", 10f),
            NearbyRow(3, "Gamma", 20f),
        )
        val step1 = stabilizer.stabilize(initial, frozen = false) { it.id }
        assertEquals(listOf(1, 2, 3), step1.map { it.id })

        // While frozen, distances flip completely and a new closer item (4) arrives.
        // Existing items must remain [1, 2, 3] with updated distances, and newcomer 4 appends at end.
        val resortedWithNewcomer = listOf(
            NearbyRow(4, "Delta", 1f),
            NearbyRow(3, "Gamma", 2f),
            NearbyRow(2, "Beta", 8f),
            NearbyRow(1, "Alpha", 35f),
        )
        val step2 = stabilizer.stabilize(resortedWithNewcomer, frozen = true) { it.id }
        assertEquals(listOf(1, 2, 3, 4), step2.map { it.id })
        assertEquals(35f, step2[0].distanceMeters, 0.001f)
        assertEquals(2f, step2[2].distanceMeters, 0.001f)
        assertEquals(1f, step2[3].distanceMeters, 0.001f)

        // While still frozen, item 2 disappears and item 5 arrives at the top of live sort.
        // Remaining items keep [1, 3, 4] and 5 appends at the end.
        val afterRemovalAndNewcomer = listOf(
            NearbyRow(5, "Epsilon", 0.5f),
            NearbyRow(4, "Delta", 1.5f),
            NearbyRow(3, "Gamma", 3f),
            NearbyRow(1, "Alpha", 40f),
        )
        val step3 = stabilizer.stabilize(afterRemovalAndNewcomer, frozen = true) { it.id }
        assertEquals(listOf(1, 3, 4, 5), step3.map { it.id })

        // Unfreezing immediately resumes live-sorted order.
        val step4 = stabilizer.stabilize(afterRemovalAndNewcomer, frozen = false) { it.id }
        assertEquals(listOf(5, 4, 3, 1), step4.map { it.id })

        // Empty list while frozen is handled cleanly.
        val step5 = stabilizer.stabilize(emptyList<NearbyRow>(), frozen = true) { it.id }
        assertTrue(step5.isEmpty())
    }

    @Test
    fun motionAndFrozenListGuardrailsAreWiredAcrossAllTargetSurfaces() {
        val accessibleSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.components")
        assertTrue(accessibleSrc.contains("fun rememberReducedMotionEnabled()"))
        assertTrue(accessibleSrc.contains("ContentObserver"))
        assertTrue(accessibleSrc.contains("Settings.Global.ANIMATOR_DURATION_SCALE"))
        assertTrue(accessibleSrc.contains("LocalReduceMotionPreference"))

        val logoSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.logo")
        assertTrue(logoSrc.contains("rememberReducedMotionEnabled()"))
        assertTrue(logoSrc.contains("Animatable("))
        assertFalse(logoSrc.contains("rememberInfiniteTransition"))
        assertFalse(logoSrc.contains("withFrameMillis"))

        val crystalLoaderSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.crystal")
        assertTrue(crystalLoaderSrc.contains("rememberReducedMotionEnabled()"))
        assertTrue(crystalLoaderSrc.contains("Animatable("))
        assertFalse(crystalLoaderSrc.contains("rememberInfiniteTransition"))

        val crystalLogoSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.crystal")
        assertTrue(crystalLogoSrc.contains("rememberReducedMotionEnabled()"))
        assertTrue(crystalLogoSrc.contains("Animatable("))
        assertFalse(crystalLogoSrc.contains("rememberInfiniteTransition"))

        val errorRecoverySrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(errorRecoverySrc.contains("boundedAnimation = true"))

        val teleportModalSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.crystal")
        assertTrue(teleportModalSrc.contains("rememberReducedMotionEnabled()"))

        val teleportHeroSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui.crystal")
        assertTrue(teleportHeroSrc.contains("rememberReducedMotionEnabled()"))

        val moreSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(moreSrc.contains("settings_reduce_motion_toggle"))
        assertTrue(moreSrc.contains("R.string.settings_reduce_motion"))
        val settingsStrings = resolveAppLocaleCatalogFile("src/main/res/values/strings_settings.xml").readText()
        assertTrue(settingsStrings.contains(">Reduce motion<"))

        val areaSearchSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(areaSearchSrc.contains("FeatureWorldToolsR.string.world_area_search_freeze_order"))
        assertTrue(areaSearchSrc.contains("area_filter_freeze_order"))
        assertTrue(areaSearchSrc.contains("onFocusChanged"))
        assertTrue(areaSearchSrc.contains("isScrollInProgress"))
        assertTrue(areaSearchSrc.contains("rememberFrozenOrderList"))
        assertTrue(areaSearchSrc.contains("key = { it.localId }"))
        val worldStrings = resolveAppLocaleCatalogFile("src/main/res/values/strings_world.xml").readText()
        assertTrue(worldStrings.contains(">Freeze order<"))

        val peopleSrc = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(peopleSrc.contains("R.string.social_radar_freeze_order"))
        assertTrue(peopleSrc.contains("radar_toggle_freeze_order"))
        assertTrue(peopleSrc.contains("onFocusChanged"))
        assertTrue(peopleSrc.contains("isScrollInProgress"))
        assertTrue(peopleSrc.contains("rememberFrozenOrderList"))
        assertTrue(peopleSrc.contains("key = { it.id }"))
        val socialStrings = resolveAppLocaleCatalogFile("src/main/res/values/strings_social.xml").readText()
        assertTrue(socialStrings.contains(">Freeze order<"))
    }

    @Test
    fun motionResolverDifferentiatesExpressiveStandardAndCollapsedProfiles() {
        val expressive = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = false,
            powerOrThermalSuspended = false,
        )
        assertEquals(MotionProfile.EXPRESSIVE, expressive.effectiveProfile)
        assertTrue(expressive.isExpressiveActive)
        assertTrue(expressive.isSpringSettle)
        assertFalse(expressive.isMotionCollapsed)
        assertTrue(expressive.toggleSlideDurationMs > 0)

        val standard = MotionResolver.resolve(
            motionProfile = MotionProfile.STANDARD,
            reducedMotion = false,
            powerOrThermalSuspended = false,
        )
        assertEquals(MotionProfile.STANDARD, standard.effectiveProfile)
        assertFalse(standard.isExpressiveActive)
        assertFalse(standard.isSpringSettle)
        assertFalse(standard.isMotionCollapsed)
        assertTrue(standard.toggleSlideDurationMs > 0)

        val reduced = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = true,
            powerOrThermalSuspended = false,
        )
        assertTrue(reduced.isMotionCollapsed)
        assertEquals(0, reduced.toggleSlideDurationMs)
        assertEquals(0, reduced.settleDurationMs)
        assertEquals(0, reduced.pressDurationMs)

        val suspended = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = false,
            powerOrThermalSuspended = true,
        )
        assertTrue(suspended.isMotionCollapsed)
        assertEquals(0, suspended.toggleSlideDurationMs)
        assertEquals(0, suspended.settleDurationMs)
    }

    @Test
    fun effectiveMotionHelperAndSkinSwitchControlAreWiredToLocalLinkpointMotion() {
        val componentsSrc = KotlinPackageSourceLookup.readPackageSource("viewer-ui-components", "app.linkpoint.viewer.ui.components")
        assertTrue(componentsSrc.contains("fun rememberEffectiveLinkpointMotion("))
        assertTrue(componentsSrc.contains("motion.toggleSlideSpec()"))
    }
}
