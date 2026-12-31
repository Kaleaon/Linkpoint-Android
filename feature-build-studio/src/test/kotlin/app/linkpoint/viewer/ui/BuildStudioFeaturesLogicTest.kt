package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

class BuildStudioFeaturesLogicTest {

    @Test
    fun localeFormattersParseDecimalHandlesCommaAndDotLocalesSafely() {
        val de = Locale.GERMANY
        val fr = Locale.FRANCE
        val root = Locale.ROOT

        assertEquals(1.25f, LocaleFormatters.parseFloat("1,25", de)!!, 1e-5f)
        assertEquals(1.25f, LocaleFormatters.parseFloat("1.25", de)!!, 1e-5f)
        assertEquals(-3.5f, LocaleFormatters.parseFloat("-3,5", fr)!!, 1e-5f)
        assertEquals(1250.5f, LocaleFormatters.parseFloat("1 250,5", fr)!!, 1e-4f)
        assertEquals(0.75f, LocaleFormatters.parseFloat("0.75", root)!!, 1e-5f)

        val roundTripDe = LocaleFormatters.formatTrimmedDecimal(2.4, 2, de)
        assertEquals("2,4", roundTripDe)
        assertEquals(2.4f, LocaleFormatters.parseFloat(roundTripDe, de)!!, 1e-5f)

        assertNull(LocaleFormatters.parseFloat("", de))
        assertNull(LocaleFormatters.parseFloat("abc", de))
        assertNull(LocaleFormatters.parseFloat("1,2,3", de))
        assertNull(LocaleFormatters.parseFloat("NaN", root))
        assertNull(LocaleFormatters.parseFloat("Infinity", root))
    }

    @Test
    fun canModifyObjectEnforcesOwnerGroupAndEveryonePermissions() {
        val agent = UUID.randomUUID()
        val other = UUID.randomUUID()
        val group = UUID.randomUUID()
        val objId = UUID.randomUUID()

        assertTrue(BuildStudioFeaturesLogic.canModifyObject(null, agent, group))
        assertTrue(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(objectId = objId, ownerId = agent),
                agent,
                group,
            ),
        )
        assertTrue(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(
                    objectId = objId,
                    ownerId = agent,
                    ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                ),
                agent,
                group,
            ),
        )
        assertFalse(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(
                    objectId = objId,
                    ownerId = agent,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                ),
                agent,
                group,
            ),
        )
        assertFalse(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(
                    objectId = objId,
                    ownerId = other,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    groupId = group,
                    groupMask = ObjectPermissionsLogic.PERM_COPY,
                ),
                agent,
                group,
            ),
        )
        assertTrue(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(
                    objectId = objId,
                    ownerId = other,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    groupId = group,
                    groupMask = ObjectPermissionsLogic.PERM_MODIFY,
                ),
                agent,
                group,
            ),
        )
        assertTrue(
            BuildStudioFeaturesLogic.canModifyObject(
                ObjectInspectInfo(
                    objectId = objId,
                    ownerId = other,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
                ),
                agent,
                null,
            ),
        )
    }

    @Test
    fun buildFlexibleAndPhysicsParamsParseCommaDecimalsAndClampRanges() {
        val de = Locale.GERMANY
        val flex = BuildStudioFeaturesLogic.buildFlexibleParams(
            softness = 5,
            gravity = 15f,
            drag = -2f,
            wind = 4.5f,
            tension = 2.5f,
            forceXRaw = "1,5",
            forceYRaw = "-2,25",
            forceZRaw = "20,0",
            locale = de,
        )
        assertNotNull(flex)
        assertEquals(3, flex!!.softness)
        assertEquals(10f, flex.gravity, 1e-4f)
        assertEquals(0f, flex.drag, 1e-4f)
        assertEquals(1.5f, flex.force.x, 1e-4f)
        assertEquals(-2.25f, flex.force.y, 1e-4f)
        assertEquals(10f, flex.force.z, 1e-4f)

        val physics = BuildStudioFeaturesLogic.buildPhysicsData(
            shapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
            densityRaw = "1200,5",
            frictionRaw = "0,75",
            restitutionRaw = "0,4",
            gravityRaw = "1,2",
            locale = de,
        )
        assertNotNull(physics)
        assertEquals(ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL, physics!!.physicsShapeType)
        assertEquals(1200.5f, physics.density, 1e-3f)
        assertEquals(0.75f, physics.friction, 1e-4f)
        assertEquals(0.4f, physics.restitution, 1e-4f)
        assertEquals(1.2f, physics.gravityMultiplier, 1e-4f)

        assertNull(
            BuildStudioFeaturesLogic.buildPhysicsData(
                shapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                densityRaw = "not-a-number",
                frictionRaw = "0,6",
                restitutionRaw = "0,5",
                gravityRaw = "1",
                locale = de,
            ),
        )
    }

    @Test
    fun screenBuildRegistryIncludesAndSelectsFeaturesSubView() {
        val entries = ScreenSubViewRegistry.CSUB[ScreenSubViewRegistry.SCREEN_BUILD].orEmpty()
        assertTrue(entries.any { it.id == "features" })
        val registry = ScreenSubViewRegistry()
        registry.select(ScreenSubViewRegistry.SCREEN_BUILD, "features")
        assertEquals("features", registry.activeSubView(ScreenSubViewRegistry.SCREEN_BUILD))
    }

    @Test
    fun buildReflectionProbeParamsParsesLocaleDecimalsClampsAndRejectsInvalidValues() {
        val de = Locale.GERMANY
        val probe = BuildStudioFeaturesLogic.buildReflectionProbeParams(
            ambiance = 0.35f,
            clipDistanceRaw = "0,25",
            isBox = true,
            updateMode = BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC_MIRROR,
            locale = de,
        )
        assertNotNull(probe)
        assertEquals(0.35f, probe!!.ambiance, 1e-4f)
        assertEquals(0.25f, probe.clipDistance, 1e-4f)
        assertTrue(probe.isBox)
        assertTrue(probe.isDynamic)
        assertTrue(probe.isMirror)
        assertEquals(
            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC_MIRROR,
            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.fromParams(probe),
        )

        val clamped = BuildStudioFeaturesLogic.buildReflectionProbeParams(
            ambiance = -5f,
            clipDistanceRaw = "-10",
            isBox = false,
            updateMode = BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.MIRROR,
            locale = Locale.ROOT,
        )
        assertNotNull(clamped)
        assertEquals(0f, clamped!!.ambiance, 1e-4f)
        assertEquals(0f, clamped.clipDistance, 1e-4f)
        assertFalse(clamped.isBox)
        assertFalse(clamped.isDynamic)
        assertTrue(clamped.isMirror)

        assertNull(
            BuildStudioFeaturesLogic.buildReflectionProbeParams(
                ambiance = Float.NaN,
                clipDistanceRaw = "0.25",
                isBox = false,
                updateMode = BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.STATIC,
                locale = Locale.ROOT,
            ),
        )
        assertNull(
            BuildStudioFeaturesLogic.buildReflectionProbeParams(
                ambiance = 0.5f,
                clipDistanceRaw = "not-a-number",
                isBox = false,
                updateMode = BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.STATIC,
                locale = Locale.ROOT,
            ),
        )
    }

    @Test
    fun reflectionProbeAndAnimeshEligibilityFollowSecondLifeRules() {
        val prim = SimObject(localId = 10L, parentId = 0L)
        val mesh = SimObject(localId = 11L, parentId = 0L, sculpt = SculptInfo(UUID.randomUUID(), 5))
        val sculpt = SimObject(localId = 12L, parentId = 0L, sculpt = SculptInfo(UUID.randomUUID(), 1))
        val childPrim = SimObject(localId = 13L, parentId = 10L)

        assertTrue(BuildStudioFeaturesLogic.canEnableReflectionProbe(prim))
        assertTrue(BuildStudioFeaturesLogic.canEnableReflectionProbe(sculpt))
        assertFalse(BuildStudioFeaturesLogic.canEnableReflectionProbe(mesh))

        assertTrue(BuildStudioFeaturesLogic.canEditAnimesh(prim, canModify = true, isConnected = true))
        assertTrue(BuildStudioFeaturesLogic.canEditAnimesh(mesh, canModify = true, isConnected = true))
        assertFalse(BuildStudioFeaturesLogic.canEditAnimesh(childPrim, canModify = true, isConnected = true))
        assertFalse(BuildStudioFeaturesLogic.canEditAnimesh(prim, canModify = false, isConnected = true))
        assertFalse(BuildStudioFeaturesLogic.canEditAnimesh(prim, canModify = true, isConnected = false))
    }

    @Test
    fun buildFeaturesSnapshotCapturesReflectionProbeAndAnimeshState() {
        val probe = ReflectionProbeParams(
            ambiance = 0.4f,
            clipDistance = 0.5f,
            isBox = true,
            isDynamic = true,
            isMirror = false,
        )
        val obj = SimObject(
            localId = 99L,
            reflectionProbe = probe,
            isAnimesh = true,
            physicalMaterial = PhysicalMaterial.METAL,
        )
        val snapshot = BuildFeaturesSnapshot.from(obj)
        assertEquals(probe, snapshot.reflectionProbe)
        assertTrue(snapshot.isAnimesh)
        assertEquals(PhysicalMaterial.METAL, snapshot.physicalMaterial)
    }
}
