package app.linkpoint.core

import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.MAX_POINT_SHADOWS
import app.linkpoint.core.scene.MAX_SPOT_SHADOWS
import app.linkpoint.core.scene.POINT_SHADOW_DETAIL_MIN
import app.linkpoint.core.scene.POINT_SHADOW_HYSTERESIS_FACTOR
import app.linkpoint.core.scene.POINT_SHADOW_MAP_SIZE_MAX
import app.linkpoint.core.scene.POINT_SHADOW_MAP_SIZE_MIN
import app.linkpoint.core.scene.POINT_SHADOW_MAX_DISTANCE_METERS
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT
import app.linkpoint.core.scene.SPOT_SHADOW_DETAIL_MIN
import app.linkpoint.core.scene.SPOT_SHADOW_HYSTERESIS_FACTOR
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_DEFAULT
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_MAX
import app.linkpoint.core.scene.SPOT_SHADOW_MAP_SIZE_MIN
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.pointShadowPriority
import app.linkpoint.core.scene.resolveMaxPointShadowLights
import app.linkpoint.core.scene.resolvePointShadowContactShadows
import app.linkpoint.core.scene.resolvePointShadowMapSize
import app.linkpoint.core.scene.resolveSpotShadowContactShadows
import app.linkpoint.core.scene.resolveSpotShadowMapSize
import app.linkpoint.core.scene.selectPointShadowLights
import app.linkpoint.core.scene.selectSpotShadowLights
import app.linkpoint.core.scene.spotShadowPriority
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/**
 * Spot shadow-map assignment (design §6, E-3 spot shadows; pinned official
 * viewer cf58687 — spec-capture browser-task:f45bf288 + raw-read follow-up):
 * the 2 maps, the ≥ 2 gate, spots only, and the projected-pixel-area
 * priority (ported as the `(radius/distance)²` proxy at the doubly-offset
 * point: `position + direction × radius − cameraAt × radius`,
 * `llvovolume.cpp:3342–3350`).
 */
class SpotShadowTest {
    private val cam = Vec3.ZERO

    /** Camera looking down −Z (the at-axis used by every vector below). */
    private val camAt = Vec3(0f, 0f, -1f)
    private val texId = UUID(0x1234L, 0x5678L)

    private fun spot(
        localId: Long,
        position: Vec3,
        radius: Float = 5f,
        direction: Vec3 = Vec3(0f, 0f, -1f),
    ) = FilamentLightSpec(
        localId = localId,
        isSpot = true,
        position = position,
        direction = direction,
        colorR = 1f, colorG = 1f, colorB = 1f,
        intensityCandela = 10f,
        falloff = radius * 1.5f,
        radius = radius,
        spotInner = 0.785f, spotOuter = 0.785f,
        projectionTexture = texId,
    )

    private fun point(
        localId: Long,
        position: Vec3,
        radius: Float = 20f,
        intensityCandela: Float = 10f,
    ) = FilamentLightSpec(
        localId = localId,
        isSpot = false,
        position = position,
        direction = null,
        colorR = 1f, colorG = 1f, colorB = 1f,
        intensityCandela = intensityCandela,
        falloff = radius * 1.5f,
        radius = radius,
        spotInner = 0f, spotOuter = 0f,
        projectionTexture = null,
    )

    // ---- gate ----

    @Test fun gateOffBelowTwo() {
        val specs = listOf(spot(1, Vec3(0f, 0f, 10f)))
        assertTrue(selectSpotShadowLights(specs, cam, camAt, 0).isEmpty())
        assertTrue(selectSpotShadowLights(specs, cam, camAt, 1).isEmpty())
        assertEquals(SPOT_SHADOW_DETAIL_MIN, 2)
    }

    @Test fun gateOnAtTwoAndAbove() {
        val specs = listOf(spot(1, Vec3(0f, 0f, 10f)))
        assertEquals(setOf(1L), selectSpotShadowLights(specs, cam, camAt, 2))
        assertEquals(setOf(1L), selectSpotShadowLights(specs, cam, camAt, 3))
        assertEquals(SHADOW_DETAIL_DEFAULT, 2)
    }

    // ---- spots only, cap 2 ----

    @Test fun pointLightsNeverWin() {
        // A huge close point light still loses to a small far spot: the
        // viewer's 2 maps are spot maps only (mShadowSpotLight[2]).
        val specs = listOf(point(1, Vec3(1f, 0f, 0f)), spot(2, Vec3(0f, 0f, 50f)))
        assertEquals(setOf(2L), selectSpotShadowLights(specs, cam, camAt, 2))
    }

    @Test fun capIsTwoHighestPriorities() {
        assertEquals(MAX_SPOT_SHADOWS, 2)
        val specs = listOf(
            spot(1, Vec3(0f, 0f, 30f)), // far, low priority
            spot(2, Vec3(0f, 0f, 10f)), // near, high priority
            spot(3, Vec3(0f, 0f, 20f)), // mid
        )
        assertEquals(setOf(2L, 3L), selectSpotShadowLights(specs, cam, camAt, 2))
    }

    @Test fun emptyAndNoSpotsAreEmpty() {
        assertTrue(selectSpotShadowLights(emptyList(), cam, camAt, 2).isEmpty())
        assertTrue(selectSpotShadowLights(listOf(point(1, Vec3.ZERO)), cam, camAt, 2).isEmpty())
    }

    // ---- priority: projected area proxy ----

    @Test fun priorityGoldenAtDoublyOffsetPoint() {
        // Position (0,0,5), radius 5, shining −Z, camera looking −Z:
        // eval = (0,0,5) + (0,0,−5) − (0,0,−1)×5 = (0,0,5), d = 5,
        // priority = (5/5)² = 1.0 exactly.
        assertEquals(1.0, spotShadowPriority(spot(1, Vec3(0f, 0f, 5f)), cam, camAt).toDouble(), 0.001)
    }

    @Test fun closerBeatsFartherAtEqualRadius() {
        val near = spot(1, Vec3(0f, 0f, 10f))
        val mid = spot(2, Vec3(0f, 0f, 20f))
        val far = spot(3, Vec3(0f, 0f, 30f))
        assertTrue(spotShadowPriority(near, cam, camAt) > spotShadowPriority(far, cam, camAt))
        assertEquals(setOf(1L, 2L), selectSpotShadowLights(listOf(far, mid, near), cam, camAt, 2))
    }

    @Test fun biggerBeatsSmallerAtEqualDistance() {
        val big = spot(1, Vec3(0f, 0f, 20f), radius = 10f)
        val small = spot(2, Vec3(0f, 0f, 20f), radius = 2f)
        assertTrue(spotShadowPriority(big, cam, camAt) > spotShadowPriority(small, cam, camAt))
    }

    @Test fun doubleOffsetDecides() {
        // Same position (10,0,0), same radius 2, camera looking −Z. The two
        // offsets: shining −X → eval (8,0,2), d = √68, priority 4/68;
        // shining −Z → the offsets cancel, eval (10,0,0), d = 10, priority
        // 0.04 exactly; shining +X → eval (12,0,2), d = √148, priority
        // 4/148. The −Z case pinning eval to the light position is the
        // double-offset rule showing: without the camera-at pull-back it
        // would score (2/√104)² instead.
        val towards = spot(1, Vec3(10f, 0f, 0f), radius = 2f, direction = Vec3(-1f, 0f, 0f))
        val sideways = spot(2, Vec3(10f, 0f, 0f), radius = 2f, direction = Vec3(0f, 0f, -1f))
        val away = spot(3, Vec3(10f, 0f, 0f), radius = 2f, direction = Vec3(1f, 0f, 0f))
        assertEquals(4.0 / 68.0, spotShadowPriority(towards, cam, camAt).toDouble(), 0.0001)
        assertEquals(0.04, spotShadowPriority(sideways, cam, camAt).toDouble(), 0.0001)
        assertEquals(4.0 / 148.0, spotShadowPriority(away, cam, camAt).toDouble(), 0.0001)
        assertEquals(setOf(1L, 2L), selectSpotShadowLights(listOf(away, sideways, towards), cam, camAt, 2))
    }

    @Test fun tiesKeepInputOrder() {
        // Three identical spots: the stable sort keeps the first two in
        // input order, matching the viewer's insertion sort.
        val specs = listOf(
            spot(5, Vec3(0f, 0f, 10f)),
            spot(6, Vec3(0f, 0f, 10f)),
            spot(7, Vec3(0f, 0f, 10f)),
        )
        assertEquals(setOf(5L, 6L), selectSpotShadowLights(specs, cam, camAt, 2))
    }

    @Test fun radiusZeroScoresZero() {
        val zero = spot(1, Vec3(0f, 0f, 1f), radius = 0f)
        assertEquals(0f, spotShadowPriority(zero, cam, camAt), 0f)
        // Three candidates, cap 2: the zero-radius spot scores 0 and is out.
        val normal = spot(2, Vec3(0f, 0f, 50f))
        val nearer = spot(3, Vec3(0f, 0f, 10f))
        assertEquals(setOf(2L, 3L), selectSpotShadowLights(listOf(zero, normal, nearer), cam, camAt, 2))
    }

    @Test fun cameraOnEvalPointIsFinite() {
        // Spot at the origin, radius 5, shining −Z, camera at the origin
        // looking −Z: eval = (0,0,0) + (0,0,−5) − (0,0,−1)×5 = (0,0,0),
        // so distance clamps to 0.001 and priority is (5/0.001)² — finite,
        // not infinite/NaN.
        val s = spot(1, Vec3(0f, 0f, 0f), radius = 5f)
        val p = spotShadowPriority(s, Vec3(0f, 0f, 0f), camAt)
        assertTrue(p.isFinite())
        // 0.001f is not exactly 0.001 in float32, so allow a small slack.
        assertEquals(25_000_000.0, p.toDouble(), 10.0)
    }

    // ---- winner hysteresis ----

    @Test fun hysteresisPreservesActiveWinnerWithinBandAndSwitchesAboveThreshold() {
        assertEquals(1.15f, SPOT_SHADOW_HYSTERESIS_FACTOR, 0f)
        // Spotlight 1 is closest (always wins slot 1).
        // Spotlight 2 (active winner) at z=20 → priority (5/20)² = 0.0625.
        // With 1.15× hysteresis bonus → effective priority 0.071875.
        val anchor = spot(1, Vec3(0f, 0f, 10f))
        val incumbent = spot(2, Vec3(0f, 0f, 20f))
        // Competitor at z=19 → priority (5/19)² ≈ 0.06925 (> 0.0625, < 0.071875).
        val closeChallenger = spot(3, Vec3(0f, 0f, 19f))
        assertTrue(spotShadowPriority(closeChallenger, cam, camAt) > spotShadowPriority(incumbent, cam, camAt))
        assertTrue(
            spotShadowPriority(closeChallenger, cam, camAt) <
                spotShadowPriority(incumbent, cam, camAt) * SPOT_SHADOW_HYSTERESIS_FACTOR,
        )
        // Without hysteresis, challenger wins.
        assertEquals(
            setOf(1L, 3L),
            selectSpotShadowLights(listOf(anchor, incumbent, closeChallenger), cam, camAt, 2),
        )
        // With previousWinners = {1, 2}, incumbent retains its slot within the 15% band.
        assertEquals(
            setOf(1L, 2L),
            selectSpotShadowLights(
                listOf(anchor, incumbent, closeChallenger),
                cam,
                camAt,
                2,
                previousWinners = setOf(1L, 2L),
            ),
        )

        // Stronger challenger at z=18 → priority (5/18)² ≈ 0.07716 (> 0.071875).
        val strongChallenger = spot(3, Vec3(0f, 0f, 18f))
        assertTrue(
            spotShadowPriority(strongChallenger, cam, camAt) >
                spotShadowPriority(incumbent, cam, camAt) * SPOT_SHADOW_HYSTERESIS_FACTOR,
        )
        assertEquals(
            setOf(1L, 3L),
            selectSpotShadowLights(
                listOf(anchor, incumbent, strongChallenger),
                cam,
                camAt,
                2,
                previousWinners = setOf(1L, 2L),
            ),
        )
    }

    @Test fun hysteresisDoesNotPromoteZeroRadiusIncumbent() {
        val zeroIncumbent = spot(1, Vec3(0f, 0f, 1f), radius = 0f)
        val normalA = spot(2, Vec3(0f, 0f, 20f))
        val normalB = spot(3, Vec3(0f, 0f, 30f))
        assertEquals(
            setOf(2L, 3L),
            selectSpotShadowLights(
                listOf(zeroIncumbent, normalA, normalB),
                cam,
                camAt,
                2,
                previousWinners = setOf(1L),
            ),
        )
    }

    // ---- spotlight contact shadows gating ----

    @Test fun spotShadowContactShadowsMatchesSunShadowTierAndPowerGating() {
        assertTrue(
            resolveSpotShadowContactShadows(
                shadowDetail = 2,
                gpuOverloaded = false,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            resolveSpotShadowContactShadows(
                shadowDetail = 3,
                gpuOverloaded = false,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveSpotShadowContactShadows(
                shadowDetail = 1,
                gpuOverloaded = false,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveSpotShadowContactShadows(
                shadowDetail = 2,
                gpuOverloaded = true,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveSpotShadowContactShadows(
                shadowDetail = 2,
                gpuOverloaded = false,
                batterySaverEnabled = true,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveSpotShadowContactShadows(
                shadowDetail = 3,
                gpuOverloaded = false,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
    }

    // ---- spotlight shadow map size scaling ----

    @Test fun spotShadowMapSizeScalesAndStaysPowerOfTwo() {
        fun isPowerOfTwoAtLeastEight(n: Int): Boolean = n >= 8 && (n and (n - 1)) == 0

        // High-end full detail gets 1024, default detail (2) gets 512, reduced scale shrinks to 256.
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MAX,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 1.0f,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_DEFAULT,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_DEFAULT,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 0.5f,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MIN,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 2,
                shadowResolutionScale = 0.5f,
            ),
        )

        // Standard tier caps at 512 and shrinks to 256 under reduced scale.
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_DEFAULT,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.STANDARD,
                shadowDetail = 3,
                shadowResolutionScale = 1.5f,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MIN,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.STANDARD,
                shadowDetail = 2,
                shadowResolutionScale = 0.5f,
            ),
        )

        // Constrained tier, GPU overload, and battery saver always cap to 256.
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MIN,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.CONSTRAINED,
                shadowDetail = 3,
                shadowResolutionScale = 1.5f,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MIN,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 1.5f,
                gpuOverloaded = true,
            ),
        )
        assertEquals(
            SPOT_SHADOW_MAP_SIZE_MIN,
            resolveSpotShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 1.5f,
                batterySaverEnabled = true,
            ),
        )

        // Exhaustive power-of-two >= 8 and non-finite input safety check.
        val scales = listOf(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, -1f, 0f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 4.0f)
        for (tier in DeviceTier.entries) {
            for (detail in 0..3) {
                for (scale in scales) {
                    for (overload in listOf(false, true)) {
                        for (battery in listOf(false, true)) {
                            val size = resolveSpotShadowMapSize(
                                deviceTier = tier,
                                shadowDetail = detail,
                                shadowResolutionScale = scale,
                                gpuOverloaded = overload,
                                batterySaverEnabled = battery,
                            )
                            assertTrue("Invalid spot shadow mapSize=$size", isPowerOfTwoAtLeastEight(size))
                            assertTrue(size in SPOT_SHADOW_MAP_SIZE_MIN..SPOT_SHADOW_MAP_SIZE_MAX)
                        }
                    }
                }
            }
        }
    }

    // ---- point-light shadow tier, detail, and power/thermal gating ----

    @Test fun pointShadowBudgetEnforcesTierDetailGovernorAndPowerGates() {
        assertEquals(2, MAX_POINT_SHADOWS)
        assertEquals(2, POINT_SHADOW_DETAIL_MIN)
        assertEquals(0, RenderTierPolicy.CONSTRAINED.maxPointLightShadows)
        assertEquals(1, RenderTierPolicy.STANDARD.maxPointLightShadows)
        assertEquals(2, RenderTierPolicy.HIGH_END.maxPointLightShadows)

        // CONSTRAINED never allows point shadows regardless of shadowDetail.
        for (detail in 0..3) {
            assertEquals(
                0,
                resolveMaxPointShadowLights(
                    deviceTier = DeviceTier.CONSTRAINED,
                    shadowDetail = detail,
                ),
            )
        }

        // STANDARD allows 0 below detail 2, and 1 at detail >= 2.
        assertEquals(0, resolveMaxPointShadowLights(DeviceTier.STANDARD, shadowDetail = 0))
        assertEquals(0, resolveMaxPointShadowLights(DeviceTier.STANDARD, shadowDetail = 1))
        assertEquals(1, resolveMaxPointShadowLights(DeviceTier.STANDARD, shadowDetail = 2))
        assertEquals(1, resolveMaxPointShadowLights(DeviceTier.STANDARD, shadowDetail = 3))

        // HIGH_END allows 0 below detail 2, 1 at detail 2, and 2 at detail >= 3.
        assertEquals(0, resolveMaxPointShadowLights(DeviceTier.HIGH_END, shadowDetail = 0))
        assertEquals(0, resolveMaxPointShadowLights(DeviceTier.HIGH_END, shadowDetail = 1))
        assertEquals(1, resolveMaxPointShadowLights(DeviceTier.HIGH_END, shadowDetail = 2))
        assertEquals(2, resolveMaxPointShadowLights(DeviceTier.HIGH_END, shadowDetail = 3))

        // Governor BALANCED / CONSERVE (allowSpotShadows = false) disables point shadows immediately.
        assertEquals(
            0,
            resolveMaxPointShadowLights(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                allowSpotShadows = false,
            ),
        )

        // Power, GPU overload, thermal throttling, and conserve policy flags all disable point shadows.
        val constrainedPolicies = listOf(
            FilamentPowerLoadPolicy(batterySaverEnabled = true),
            FilamentPowerLoadPolicy(gpuOverloaded = true),
            FilamentPowerLoadPolicy(thermalThrottling = true),
            FilamentPowerLoadPolicy(conserveMode = true),
        )
        for (policy in constrainedPolicies) {
            assertFalse(policy.allowPointLightShadows)
            assertEquals(
                0,
                resolveMaxPointShadowLights(
                    deviceTier = DeviceTier.HIGH_END,
                    shadowDetail = 3,
                    powerPolicy = policy,
                ),
            )
        }
    }

    // ---- point-light shadow map size (always 256 or 512, never 1024) ----

    @Test fun pointShadowMapSizeReturnsOnly256Or512AcrossAllInputs() {
        assertEquals(256, POINT_SHADOW_MAP_SIZE_MIN)
        assertEquals(512, POINT_SHADOW_MAP_SIZE_MAX)

        // STANDARD always uses 256px face maps.
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.STANDARD,
                shadowDetail = 3,
                shadowResolutionScale = 1.5f,
            ),
        )
        // HIGH_END uses 256px at shadowDetail == 2 and scales 512px at shadowDetail >= 3.
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
            ),
        )
        assertEquals(
            512,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 1.0f,
            ),
        )
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 0.5f,
            ),
        )
        // Overload, Battery Saver, and thermal throttling force 256px.
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                gpuOverloaded = true,
            ),
        )
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                batterySaverEnabled = true,
            ),
        )
        assertEquals(
            256,
            resolvePointShadowMapSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                thermalThrottling = true,
            ),
        )

        val scales = listOf(
            Float.NaN,
            Float.NEGATIVE_INFINITY,
            Float.POSITIVE_INFINITY,
            -2f,
            0f,
            0.25f,
            0.5f,
            0.75f,
            1.0f,
            1.5f,
            4.0f,
        )
        for (tier in DeviceTier.entries) {
            for (detail in 0..3) {
                for (scale in scales) {
                    for (overload in listOf(false, true)) {
                        for (battery in listOf(false, true)) {
                            for (thermal in listOf(false, true)) {
                                val size = resolvePointShadowMapSize(
                                    deviceTier = tier,
                                    shadowDetail = detail,
                                    shadowResolutionScale = scale,
                                    gpuOverloaded = overload,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                )
                                assertTrue(
                                    "Point shadow mapSize must be 256 or 512, got $size",
                                    size == 256 || size == 512,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun pointShadowContactShadowsRespectsTierPowerAndThermalGating() {
        assertTrue(
            resolvePointShadowContactShadows(
                shadowDetail = 2,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            resolvePointShadowContactShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(resolvePointShadowContactShadows(shadowDetail = 1, deviceTier = DeviceTier.HIGH_END))
        assertFalse(resolvePointShadowContactShadows(shadowDetail = 3, deviceTier = DeviceTier.CONSTRAINED))
        assertFalse(resolvePointShadowContactShadows(shadowDetail = 3, gpuOverloaded = true, deviceTier = DeviceTier.HIGH_END))
        assertFalse(resolvePointShadowContactShadows(shadowDetail = 3, batterySaverEnabled = true, deviceTier = DeviceTier.HIGH_END))
        assertFalse(resolvePointShadowContactShadows(shadowDetail = 3, thermalThrottling = true, deviceTier = DeviceTier.HIGH_END))
    }

    // ---- point-light shadow priority, distance cutoff, and hysteresis ----

    @Test fun pointShadowPriorityRanksByProminenceIntensityForwardWeightAndCutoff() {
        // Spotlights never score for point-light shadow slots.
        assertEquals(0f, pointShadowPriority(spot(1, Vec3(0f, 0f, -5f)), cam, camAt), 0f)

        // Zero or non-finite radius/intensity scores 0.
        assertEquals(0f, pointShadowPriority(point(1, Vec3(0f, 0f, -5f), radius = 0f), cam, camAt), 0f)
        assertEquals(0f, pointShadowPriority(point(1, Vec3(0f, 0f, -5f), intensityCandela = 0f), cam, camAt), 0f)
        assertEquals(0f, pointShadowPriority(point(1, Vec3(0f, 0f, -5f), intensityCandela = Float.NaN), cam, camAt), 0f)

        // Beyond max distance cutoff scores 0 and is excluded even when capacity is available.
        val distant = point(1, Vec3(0f, 0f, -(POINT_SHADOW_MAX_DISTANCE_METERS + 1f)), radius = 20f, intensityCandela = 500f)
        assertEquals(0f, pointShadowPriority(distant, cam, camAt), 0f)
        assertTrue(selectPointShadowLights(listOf(distant), cam, camAt, maxPointShadows = 2).isEmpty())

        // Closer beats farther at equal radius, intensity, and direction.
        val near = point(1, Vec3(0f, 0f, -6f), radius = 8f, intensityCandela = 20f)
        val far = point(2, Vec3(0f, 0f, -18f), radius = 8f, intensityCandela = 20f)
        assertTrue(pointShadowPriority(near, cam, camAt) > pointShadowPriority(far, cam, camAt))

        // Brighter beats dimmer at equal position and radius.
        val bright = point(3, Vec3(0f, 0f, -10f), radius = 8f, intensityCandela = 100f)
        val dim = point(4, Vec3(0f, 0f, -10f), radius = 8f, intensityCandela = 10f)
        assertTrue(pointShadowPriority(bright, cam, camAt) > pointShadowPriority(dim, cam, camAt))

        // In front of camera (−Z) beats behind camera (+Z) at equal distance, radius, and intensity.
        val ahead = point(5, Vec3(0f, 0f, -10f), radius = 8f, intensityCandela = 20f)
        val behind = point(6, Vec3(0f, 0f, 10f), radius = 8f, intensityCandela = 20f)
        assertTrue(pointShadowPriority(ahead, cam, camAt) > pointShadowPriority(behind, cam, camAt))
        assertEquals(setOf(5L), selectPointShadowLights(listOf(behind, ahead), cam, camAt, maxPointShadows = 1))

        // Camera sitting directly on the point light remains finite and positive.
        val onCam = pointShadowPriority(point(7, cam, radius = 8f, intensityCandela = 20f), cam, camAt)
        assertTrue(onCam.isFinite() && onCam > 0f)
    }

    @Test fun selectPointShadowLightsEnforcesCapsExcludesSpotsAndAppliesHysteresis() {
        assertEquals(1.25f, POINT_SHADOW_HYSTERESIS_FACTOR, 0f)

        val closeSpot = spot(1, Vec3(0f, 0f, -2f), radius = 15f)
        val p1 = point(10, Vec3(0f, 0f, -5f), radius = 8f, intensityCandela = 20f)
        val p2 = point(11, Vec3(0f, 0f, -10f), radius = 8f, intensityCandela = 20f)
        val p3 = point(12, Vec3(0f, 0f, -15f), radius = 8f, intensityCandela = 20f)

        // Cap 0 returns empty; cap > MAX_POINT_SHADOWS is hard-clamped to 2; spots never win.
        assertTrue(selectPointShadowLights(listOf(closeSpot, p1, p2, p3), cam, camAt, maxPointShadows = 0).isEmpty())
        assertEquals(setOf(10L), selectPointShadowLights(listOf(closeSpot, p1, p2, p3), cam, camAt, maxPointShadows = 1))
        assertEquals(setOf(10L, 11L), selectPointShadowLights(listOf(closeSpot, p1, p2, p3), cam, camAt, maxPointShadows = 2))
        assertEquals(setOf(10L, 11L), selectPointShadowLights(listOf(closeSpot, p1, p2, p3), cam, camAt, maxPointShadows = 5))

        // Stronger 1.25x hysteresis retains active incumbent within band and yields above threshold.
        val incumbent = point(20, Vec3(0f, 0f, -10f), radius = 8f, intensityCandela = 20f)
        val mildChallenger = point(21, Vec3(0f, 0f, -9.2f), radius = 8f, intensityCandela = 20f)
        val strongChallenger = point(22, Vec3(0f, 0f, -8.0f), radius = 8f, intensityCandela = 20f)

        val incPriority = pointShadowPriority(incumbent, cam, camAt)
        val mildPriority = pointShadowPriority(mildChallenger, cam, camAt)
        val strongPriority = pointShadowPriority(strongChallenger, cam, camAt)
        assertTrue(mildPriority > incPriority)
        assertTrue(mildPriority < incPriority * POINT_SHADOW_HYSTERESIS_FACTOR)
        assertTrue(strongPriority > incPriority * POINT_SHADOW_HYSTERESIS_FACTOR)

        // Without previousWinners, mild challenger wins.
        assertEquals(
            setOf(21L),
            selectPointShadowLights(listOf(incumbent, mildChallenger), cam, camAt, maxPointShadows = 1),
        )
        // With incumbent in previousWinners, incumbent holds slot against mild challenger.
        assertEquals(
            setOf(20L),
            selectPointShadowLights(
                listOf(incumbent, mildChallenger),
                cam,
                camAt,
                maxPointShadows = 1,
                previousWinners = setOf(20L),
            ),
        )
        // Strong challenger overcomes 1.25x hysteresis.
        assertEquals(
            setOf(22L),
            selectPointShadowLights(
                listOf(incumbent, strongChallenger),
                cam,
                camAt,
                maxPointShadows = 1,
                previousWinners = setOf(20L),
            ),
        )

        // Out-of-range incumbent is still dropped even with previousWinners.
        val outOfRangeIncumbent = point(30, Vec3(0f, 0f, -(POINT_SHADOW_MAX_DISTANCE_METERS + 5f)), radius = 20f)
        assertEquals(
            setOf(10L),
            selectPointShadowLights(
                listOf(outOfRangeIncumbent, p1),
                cam,
                camAt,
                maxPointShadows = 2,
                previousWinners = setOf(30L),
            ),
        )
    }
}
