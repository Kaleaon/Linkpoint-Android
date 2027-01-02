package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildMarqueeAndCopySelectionTest {

    @Test
    fun offlineBuildStudioStateModeMutualExclusivityAndMarqueeSelection() {
        val state = OfflineBuildStudioState()
        val p1 = state.createPrim(position = Vec3(10f, 10f, 20f))
        val p2 = state.createPrim(position = Vec3(14f, 10f, 20f))

        // Enabling Box Select clears Edit Linked and Copy Selection.
        state.toggleEditLinked(true)
        assertTrue(state.editLinkedEnabled)

        state.toggleBoxSelect(true)
        assertTrue(state.boxSelectEnabled)
        assertFalse(state.editLinkedEnabled)
        assertFalse(state.copySelectionEnabled)

        // Enabling Copy Selection clears Box Select and Edit Linked.
        state.toggleCopySelection(true)
        assertTrue(state.copySelectionEnabled)
        assertFalse(state.boxSelectEnabled)
        assertFalse(state.editLinkedEnabled)

        // Enabling Edit Linked clears Box Select and Copy Selection.
        state.toggleEditLinked(true)
        assertTrue(state.editLinkedEnabled)
        assertFalse(state.boxSelectEnabled)
        assertFalse(state.copySelectionEnabled)

        // Applying marquee selection updates selectedLocalIds to matching roots.
        state.applyMarqueeSelection(listOf(p1.localId, p2.localId))
        assertEquals(listOf(p1.localId, p2.localId), state.selectedLocalIds)
    }

    @Test
    fun offlineDuplicateObjectsOnRayClonesLinksetWithCenterAndRotateAndSingleStepUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        val root = state.createPrim(
            position = Vec3(10f, 10f, 20f),
            scale = Vec3(2f, 2f, 2f),
        )
        val child = state.createPrim(
            position = Vec3(12f, 10f, 20f),
            scale = Vec3(1f, 1f, 1f),
        )
        state.selectPrim(root.localId)
        state.toggleSelectPrim(child.localId)
        val linked = backend.linkObjects(listOf(root.localId, child.localId), onError = {})
        assertTrue(linked)

        val countBefore = state.primsSnapshot().size
        assertEquals(2, countBefore)

        // Copy Selection onto a sloped surface at (30, 40, 25) with copyCenters=true & copyRotates=true.
        val surfaceNormal = Vec3(0f, 1f, 0f)
        val rayEnd = Vec3(30f, 40f, 25f)
        val rayStart = Vec3(30f, 41f, 25f) // direction from rayEnd to rayStart = +Y normal
        val ok = backend.duplicateObjectsOnRay(
            localIds = listOf(root.localId),
            rayStart = rayStart,
            rayEnd = rayEnd,
            surfaceNormal = surfaceNormal,
            copyCenters = true,
            copyRotates = true,
            onError = {},
        )
        assertTrue(ok)
        assertEquals(4, state.primsSnapshot().size)
        assertEquals(OfflineSceneEditKind.CREATE, state.nextUndoEntry?.kind)

        val clonedRootId = state.selectedLocalIds.single()
        assertTrue(clonedRootId != root.localId)
        val clonedRoot = state.scene.get(clonedRootId)
        assertNotNull(clonedRoot)
        // Cloned child must have parentId == clonedRootId
        val clonedChildren = state.primsSnapshot().filter { it.parentId == clonedRootId }
        assertEquals(1, clonedChildren.size)

        // With copyRotates=true and surface normal +Y, clonedRoot rotation must differ from identity
        // and rotate local +Z toward +Y.
        val upRotated = clonedRoot!!.rotation.rotate(Vec3(0f, 0f, 1f))
        assertEquals(surfaceNormal.x, upRotated.x, 1e-3f)
        assertEquals(surfaceNormal.y, upRotated.y, 1e-3f)
        assertEquals(surfaceNormal.z, upRotated.z, 1e-3f)

        // Single-step undo removes both cloned root and cloned child.
        assertNotNull(state.undo())
        assertEquals(2, state.primsSnapshot().size)
        assertEquals(null, state.scene.get(clonedRootId))
    }

    @Test
    fun offlineDuplicateObjectsOnRayWithCopyCentersFalseOffsetsAlongZ() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val box = state.createPrim(
            position = Vec3(10f, 10f, 20f),
            scale = Vec3(2f, 2f, 4f), // halfHeight = 2f
        )

        val rayEnd = Vec3(25f, 30f, 10f)
        val rayStart = Vec3(25f, 30f, 15f) // vertical +Z normal
        val ok = backend.duplicateObjectsOnRay(
            localIds = listOf(box.localId),
            rayStart = rayStart,
            rayEnd = rayEnd,
            copyCenters = false,
            copyRotates = false,
            onError = {},
        )
        assertTrue(ok)
        val cloned = state.scene.get(state.selectedLocalIds.single())!!
        assertEquals(Quat.IDENTITY, cloned.rotation)
        // Grounded on rayEnd.z (10f) + halfHeight (2f) = 12f
        assertEquals(25f, cloned.position.x, 1e-3f)
        assertEquals(30f, cloned.position.y, 1e-3f)
        assertEquals(12f, cloned.position.z, 1e-3f)
    }

    @Test
    fun resolveBuildMarqueeFillColorReturnsTransparentWireframeInBrutalistAndTranslucentOtherwise() {
        val palette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = false)
        val brutalistFill = resolveBuildMarqueeFillColor(
            colorScheme = brutalistCs,
            chromeProfile = ChromeProfile.BRUTALIST,
            highContrast = false,
        )
        assertEquals(
            "Brutalist marquee fillColor must be Color.Transparent to avoid translucent wash or opaque 3D occlusion",
            Color.Transparent,
            brutalistFill,
        )

        val standardCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = false)
        val standardFill = resolveBuildMarqueeFillColor(
            colorScheme = standardCs,
            chromeProfile = ChromeProfile.STANDARD,
            highContrast = false,
        )
        assertTrue(
            "Non-Brutalist marquee fillColor must remain translucent (got alpha=${standardFill.alpha})",
            standardFill.alpha > 0f && standardFill.alpha < 1f,
        )

        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val lp = app.linkpoint.viewer.theme.buildLinkpointExtraColors(palette, pack)
            val look = app.linkpoint.viewer.theme.LookResolver.resolve(pack, cs, lp)
            assertEquals(
                "Pack ${pack.key} marquee fillColor must be Color.Transparent",
                Color.Transparent,
                resolveBuildMarqueeFillColor(colorScheme = cs, look = look),
            )
            val outlinerColors = resolveBuildStudioOutlinerRowColors(
                isSelected = true,
                colorScheme = cs,
                look = look,
            )
            assertEquals(
                "Pack ${pack.key} selected outliner row fill must be opaque",
                1f,
                outlinerColors.background.alpha,
                1e-4f,
            )
        }
    }
}
