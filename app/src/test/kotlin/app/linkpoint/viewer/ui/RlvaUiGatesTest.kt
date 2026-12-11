package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.tools.RlvaEngine
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that UI screens, renderers, and drawers wire RLVa enforcement gates
 * (`@showinv`, `@showworldmap`, `@tplure`, `@fartouch`, `@shownames`, `@showloc`,
 * `@setenv`, `@camdistmin`/`@camdistmax`, `@setsphere`) while keeping emergency
 * release controls in [RlvaAuditSheet] unobstructed.
 */
class RlvaUiGatesTest {

    private fun readAppSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relativePath"),
            File("app/src/main/kotlin/$relativePath"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun `screens and drawers enforce rlva gates without hiding emergency release controls`() {
        val infoScreens = readAppSource("app/linkpoint/viewer/ui/InfoScreens.kt")
        assertTrue("InventoryScreen must check canOpenInventory()", infoScreens.contains("canOpenInventory()"))
        assertTrue("InventoryScreen must render RlvaLockedScreenPlaceholder", infoScreens.contains("RlvaLockedScreenPlaceholder"))
        assertTrue("InventoryScreen must expose inventory_rlva_locked tag", infoScreens.contains("inventory_rlva_locked"))
        assertTrue("OffersBanner must check canAcceptTeleportLure", infoScreens.contains("canAcceptTeleportLure("))
        assertTrue("OffersBanner must respect canShowNames()", infoScreens.contains("canShowNames()"))

        val mapScreen = readAppSource("app/linkpoint/viewer/ui/MapScreen.kt")
        assertTrue("MapScreen must check canOpenWorldMap()", mapScreen.contains("canOpenWorldMap()"))
        assertTrue("MapScreen must render RlvaLockedScreenPlaceholder", mapScreen.contains("RlvaLockedScreenPlaceholder"))
        assertTrue("MapScreen must check canShowLocation()", mapScreen.contains("canShowLocation()"))

        val worldScreen = readAppSource("app/linkpoint/viewer/ui/WorldScreen.kt")
        assertTrue("WorldScreen quick-touch must check maxTouchDistanceMeters()", worldScreen.contains("maxTouchDistanceMeters()"))
        assertTrue("WorldScreen must render rlva_vision_sphere_overlay", worldScreen.contains("rlva_vision_sphere_overlay"))
        assertTrue("WorldScreen must observe rlvaVisionSphere", worldScreen.contains("rlvaVisionSphere"))

        val actionSheet = readAppSource("app/linkpoint/viewer/ui/WorldActionSheet.kt")
        assertTrue("WorldActionSheet must check maxTouchDistanceMeters()", actionSheet.contains("maxTouchDistanceMeters()"))
        assertTrue("WorldActionSheet must check canShowNames()", actionSheet.contains("canShowNames()"))

        val phototools = readAppSource("app/linkpoint/viewer/ui/PhototoolsDrawer.kt")
        assertTrue("PhototoolsDrawer must check canSetEnvironment()", phototools.contains("canSetEnvironment()"))
        assertTrue("PhototoolsDrawer must expose phototools_rlva_env_locked tag", phototools.contains("phototools_rlva_env_locked"))

        val peopleScreens = readAppSource("app/linkpoint/viewer/ui/PeopleScreens.kt")
        assertTrue("PeopleScreens must check canShowNames()", peopleScreens.contains("canShowNames()"))
        assertTrue("PeopleScreens must check canShowLocation()", peopleScreens.contains("canShowLocation()"))

        val root = readAppSource("app/linkpoint/viewer/ui/Root.kt")
        assertTrue("Root must check canShowLocation()", root.contains("canShowLocation()"))

        val socialRlva = readAppSource("app/linkpoint/viewer/ui/SocialAndRlvaUi.kt")
        assertTrue("RlvaAuditSheet must always retain emergency clear chip", socialRlva.contains("rlva_emergency_clear"))
        assertTrue("RlvaAuditSheet must always retain disable RLVa chip", socialRlva.contains("rlva_disable_button"))

        val filamentRenderer = readAppSource("app/linkpoint/viewer/world/WorldRenderer.kt")
        assertTrue("WorldRenderer must apply RLVa min/max distance limits", filamentRenderer.contains("applyDistanceLimits("))

        val glesRenderer = readAppSource("app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
        assertTrue("GlesWorldRenderer must apply RLVa min/max distance limits", glesRenderer.contains("applyDistanceLimits("))
    }

    @Test
    fun `vision sphere overlay alpha and camera distance restore cleanly when rlva is cleared`() {
        val rlva = RlvaEngine(enabled = true)
        val rig = CameraRig()
        val objId = UUID.randomUUID()

        rlva.processCommand(
            objId,
            "Blindfold",
            "@camdistmin:1.5=n,camdistmax:3.0=n,setsphere=n,setsphere_distmin:0.5=force,setsphere_distmax:3.0=force,setsphere_valuemax:0.9=force",
        )
        rig.applyDistanceLimits(rlva.minCameraDistanceMeters(), rlva.maxCameraDistanceMeters())
        assertEquals(3.0f, rig.distance, 1e-3f)
        assertTrue(rlva.visionSphereState().active)
        assertTrue(rlva.visionSphereState().computeOverlayAlpha(rig.distance) > 0.8f)

        rlva.clearAll()
        rig.applyDistanceLimits(rlva.minCameraDistanceMeters(), rlva.maxCameraDistanceMeters())
        assertFalse(rlva.visionSphereState().active)
        assertEquals(0f, rlva.visionSphereState().computeOverlayAlpha(rig.distance), 1e-3f)
        rig.zoom(5.0f)
        assertEquals(8.0f, rig.distance, 1e-3f)
    }
}
