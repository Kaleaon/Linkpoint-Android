package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.LinksetRules
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BuildStudioLinksetOutlinerLogicTest {

    private fun prim(
        localId: Long,
        parentId: Long = 0L,
        updateFlags: Long = 0L,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        position = Vec3(128f, 128f, 25f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        updateFlags = updateFlags,
    )

    @Test
    fun buildLiveOutlinerPartsMapsRootChildrenScriptedLockedAndFallbackNames() {
        val root = prim(localId = 100L)
        val childScripted = prim(localId = 101L, parentId = 100L, updateFlags = 0x00000004L)
        val childLocked = prim(localId = 102L, parentId = 100L)
        val childUnnamed = prim(localId = 103L, parentId = 100L)
        val rootId = requireNotNull(root.fullId)
        val doorId = requireNotNull(childScripted.fullId)
        val beamId = requireNotNull(childLocked.fullId)

        val lockedOwnerMask = InventoryPermissions.PERM_ALL and ObjectPermissionsLogic.PERM_MOVE.inv()
        val propsMap = mapOf(
            rootId to ObjectPropertiesInfo(
                objectId = rootId,
                name = "Main Cabin",
                ownerMask = InventoryPermissions.PERM_ALL,
            ),
            doorId to ObjectPropertiesInfo(
                objectId = doorId,
                name = "Front Door",
                ownerMask = InventoryPermissions.PERM_ALL,
            ),
            beamId to ObjectPropertiesInfo(
                objectId = beamId,
                name = "Roof Beam",
                ownerMask = lockedOwnerMask,
            ),
        )

        val parts = buildLiveOutlinerParts(
            members = listOf(root, childScripted, childLocked, childUnnamed),
            propsMap = propsMap,
            propsLookup = { _, _ -> null },
            knownNames = emptyMap(),
        )

        assertEquals(4, parts.size)

        assertEquals(1, parts[0].linkIndex)
        assertTrue(parts[0].isRoot)
        assertFalse(parts[0].isChildInLinkset)
        assertEquals("Main Cabin", parts[0].name)
        assertFalse(parts[0].isScripted)
        assertFalse(parts[0].isLocked)
        assertTrue(parts[0].propertiesLoaded)

        assertEquals(2, parts[1].linkIndex)
        assertFalse(parts[1].isRoot)
        assertTrue(parts[1].isChildInLinkset)
        assertEquals("Front Door", parts[1].name)
        assertTrue(parts[1].isScripted)
        assertFalse(parts[1].isLocked)

        assertEquals(3, parts[2].linkIndex)
        assertEquals("Roof Beam", parts[2].name)
        assertFalse(parts[2].isScripted)
        assertTrue(parts[2].isLocked)

        assertEquals(4, parts[3].linkIndex)
        assertEquals("#103", parts[3].name)
        assertFalse(parts[3].propertiesLoaded)
    }

    @Test
    fun buildOfflineOutlinerPartsGroupsLinksetsAndPreservesStandalonePrims() {
        val scene = SceneStore()
        val chairRoot = prim(localId = 1001L)
        val chairLegA = prim(localId = 1003L, parentId = 1001L)
        val chairLegB = prim(localId = 1002L, parentId = 1001L)
        val standaloneLamp = prim(localId = 1004L)
        scene.putForTest(chairRoot)
        scene.putForTest(chairLegA)
        scene.putForTest(chairLegB)
        scene.putForTest(standaloneLamp)

        val names = mapOf(
            1001L to "Chair Seat",
            1002L to "Left Leg",
            1003L to "Right Leg",
            1004L to "Floor Lamp",
        )
        val parts = buildOfflineOutlinerParts(
            scene = scene,
            prims = scene.snapshot(),
            nameResolver = { names[it.localId] ?: "Box" },
            isScriptedResolver = { it == 1004L },
            isLockedResolver = { it == 1003L },
        )

        assertEquals(listOf(1001L, 1002L, 1003L, 1004L), parts.map { it.localId })
        assertEquals(listOf(1, 2, 3, 1), parts.map { it.linkIndex })
        assertEquals(listOf(true, false, false, true), parts.map { it.isRoot })
        assertEquals(listOf(3, 3, 3, 1), parts.map { it.groupSize })
        assertTrue(parts[2].isLocked)
        assertTrue(parts[3].isScripted)

        val collapsed = filterBuildStudioOutlinerParts(
            parts = parts,
            query = "",
            filter = BuildStudioOutlinerFilter.ALL,
            collapsedGroupRoots = setOf(1001L),
        )
        assertEquals(listOf(1001L, 1004L), collapsed.map { it.localId })
    }

    @Test
    fun filterBuildStudioOutlinerPartsSupportsNameLinkIndexLocalIdAndFilterChips() {
        val parts = listOf(
            BuildStudioOutlinerPart(
                localId = 500L,
                fullId = UUID(0L, 500L),
                linkIndex = 1,
                isRoot = true,
                isChildInLinkset = false,
                groupRootLocalId = 500L,
                groupSize = 4,
                name = "Main Cabin",
                isScripted = false,
                isLocked = false,
                propertiesLoaded = true,
            ),
            BuildStudioOutlinerPart(
                localId = 501L,
                fullId = UUID(0L, 501L),
                linkIndex = 2,
                isRoot = false,
                isChildInLinkset = true,
                groupRootLocalId = 500L,
                groupSize = 4,
                name = "Front Door",
                isScripted = true,
                isLocked = false,
                propertiesLoaded = true,
            ),
            BuildStudioOutlinerPart(
                localId = 502L,
                fullId = UUID(0L, 502L),
                linkIndex = 3,
                isRoot = false,
                isChildInLinkset = true,
                groupRootLocalId = 500L,
                groupSize = 4,
                name = "Window Frame",
                isScripted = false,
                isLocked = false,
                propertiesLoaded = true,
            ),
            BuildStudioOutlinerPart(
                localId = 503L,
                fullId = UUID(0L, 503L),
                linkIndex = 4,
                isRoot = false,
                isChildInLinkset = true,
                groupRootLocalId = 500L,
                groupSize = 4,
                name = "Roof Beam",
                isScripted = true,
                isLocked = true,
                propertiesLoaded = true,
            ),
        )

        assertEquals(
            listOf(502L),
            filterBuildStudioOutlinerParts(parts, "window", BuildStudioOutlinerFilter.ALL).map { it.localId },
        )
        assertEquals(
            listOf(502L),
            filterBuildStudioOutlinerParts(parts, "#3", BuildStudioOutlinerFilter.ALL).map { it.localId },
        )
        assertEquals(
            listOf(501L),
            filterBuildStudioOutlinerParts(parts, "501", BuildStudioOutlinerFilter.ALL).map { it.localId },
        )
        assertEquals(
            listOf(501L, 503L),
            filterBuildStudioOutlinerParts(parts, "", BuildStudioOutlinerFilter.SCRIPTED).map { it.localId },
        )
        assertEquals(
            listOf(503L),
            filterBuildStudioOutlinerParts(parts, "", BuildStudioOutlinerFilter.LOCKED).map { it.localId },
        )
        assertEquals(
            listOf(503L),
            filterBuildStudioOutlinerParts(parts, "roof", BuildStudioOutlinerFilter.SCRIPTED).map { it.localId },
        )
    }

    @Test
    fun resolveOutlinerSelectionActionEnablesEditLinkedForChildrenAndPreservesMultiSelectForRoots() {
        val root = BuildStudioOutlinerPart(
            localId = 10L,
            fullId = null,
            linkIndex = 1,
            isRoot = true,
            isChildInLinkset = false,
            groupRootLocalId = 10L,
            groupSize = 2,
            name = "Root",
            isScripted = false,
            isLocked = false,
            propertiesLoaded = true,
        )
        val child = root.copy(
            localId = 11L,
            linkIndex = 2,
            isRoot = false,
            isChildInLinkset = true,
            name = "Child",
        )

        val childWhenOff = resolveOutlinerSelectionAction(child, editLinkedEnabled = false, multiSelectEnabled = true)
        assertTrue(childWhenOff.enableEditLinked)
        assertFalse(childWhenOff.toggleMultiSelect)
        assertEquals(11L, childWhenOff.targetLocalId)

        val childWhenOn = resolveOutlinerSelectionAction(child, editLinkedEnabled = true, multiSelectEnabled = false)
        assertFalse(childWhenOn.enableEditLinked)
        assertEquals(11L, childWhenOn.targetLocalId)

        val rootMultiSelect = resolveOutlinerSelectionAction(root, editLinkedEnabled = false, multiSelectEnabled = true)
        assertFalse(rootMultiSelect.enableEditLinked)
        assertTrue(rootMultiSelect.toggleMultiSelect)
        assertEquals(10L, rootMultiSelect.targetLocalId)
    }

    @Test
    fun buildLiveOutlinerPartsHandlesMax255PrimLinksetDeterministically() {
        val scene = SceneStore()
        val root = prim(localId = 1000L)
        scene.putForTest(root)
        for (i in 1 until LinksetRules.MAX_LINKSET_PRIMS) {
            scene.putForTest(prim(localId = 1000L + i, parentId = 1000L))
        }
        val members = scene.linksetMembers(root)
        assertEquals(LinksetRules.MAX_LINKSET_PRIMS, members.size)

        val parts = buildLiveOutlinerParts(
            members = members,
            propsMap = emptyMap(),
            propsLookup = { _, _ -> null },
            knownNames = emptyMap(),
        )
        assertEquals(LinksetRules.MAX_LINKSET_PRIMS, parts.size)
        assertEquals(1, parts.first().linkIndex)
        assertTrue(parts.first().isRoot)
        assertEquals(LinksetRules.MAX_LINKSET_PRIMS, parts.last().linkIndex)
        assertTrue(parts.last().isChildInLinkset)
    }

    @Test
    fun resolveBuildStudioOutlinerRowColorsEnforcesOpaqueContrastSafeBrutalistSelectionAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.textFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)
                val selected = resolveBuildStudioOutlinerRowColors(
                    isSelected = true,
                    colorScheme = cs,
                    look = look,
                    highContrast = highContrast,
                )
                assertEquals(
                    "Brutalist outliner selected row must be opaque for ${palette.key} (hc=$highContrast)",
                    1f,
                    selected.background.alpha,
                    0.0001f,
                )
                val textRatio = ColorContrast.contrastRatio(selected.textColor, selected.background)
                assertTrue(
                    "Brutalist outliner text contrast $textRatio < $expectedFloor for ${palette.key} (hc=$highContrast)",
                    textRatio >= expectedFloor - 0.01,
                )
                val indexRatio = ColorContrast.contrastRatio(selected.indexColor, selected.background)
                assertTrue(
                    "Brutalist outliner index contrast $indexRatio < $expectedFloor for ${palette.key} (hc=$highContrast)",
                    indexRatio >= expectedFloor - 0.01,
                )
            }
        }

        val defaultPalette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val stdLook = LookResolver.resolve(LayoutPacks.DEFAULT, stdCs, stdExtra, highContrast = false)
        val stdSelected = resolveBuildStudioOutlinerRowColors(
            isSelected = true,
            colorScheme = stdCs,
            look = stdLook,
            highContrast = false,
        )
        assertTrue(
            "Non-Brutalist outliner selected row must remain translucent (got alpha=${stdSelected.background.alpha})",
            stdSelected.background.alpha > 0f && stdSelected.background.alpha < 1f,
        )
    }
}
