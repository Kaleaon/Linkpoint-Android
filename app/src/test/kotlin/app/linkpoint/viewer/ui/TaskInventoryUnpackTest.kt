package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.selectRezzedBoxCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TaskInventoryUnpackTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun selectRezzedBoxCandidateRejectsObjectsOwnedByOtherResidents() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val otherObjId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val rezTarget = Vec3(128f, 128f, 30f)

        val strangerBox = SimObject(
            localId = 100L,
            fullId = otherObjId,
            ownerId = otherId,
            position = rezTarget,
        )
        val props = mapOf(
            otherObjId to ObjectPropertiesInfo(
                objectId = otherObjId,
                name = "Cyberpunk Jacket Box",
                ownerId = otherId,
            ),
        )

        val selected = selectRezzedBoxCandidate(
            candidates = listOf(strangerBox),
            selfId = selfId,
            boxName = "Cyberpunk Jacket Box",
            objectProperties = props,
            rezTarget = rezTarget,
        )
        assertNull("Must never select an object owned by another resident", selected)
    }

    @Test
    fun selectRezzedBoxCandidateReturnsNullWhenSelfIdIsUnknownOrOwnedObjectIsFarAndUnnamed() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val rezTarget = Vec3(128f, 128f, 30f)
        val farOwned = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            ownerId = selfId,
            position = Vec3(200f, 200f, 30f),
        )

        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(farOwned),
                selfId = null,
                boxName = "Starter Box",
                objectProperties = emptyMap(),
                rezTarget = rezTarget,
            ),
        )
        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(farOwned),
                selfId = selfId,
                boxName = "Starter Box",
                objectProperties = emptyMap(),
                rezTarget = rezTarget,
            ),
        )
    }

    @Test
    fun selectRezzedBoxCandidateMatchesOwnedObjectByNameOrProximity() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val rezTarget = Vec3(128f, 128f, 30f)

        val strangerNear = SimObject(localId = 1L, fullId = UUID.randomUUID(), ownerId = otherId, position = rezTarget)
        val ownedNear = SimObject(localId = 2L, fullId = UUID.randomUUID(), ownerId = selfId, position = Vec3(129f, 128f, 30f))
        val ownedNamedFarId = UUID.randomUUID()
        val ownedNamedFar = SimObject(localId = 3L, fullId = ownedNamedFarId, ownerId = selfId, position = Vec3(150f, 150f, 30f))

        // Proximity match when properties have not arrived yet.
        val byProximity = selectRezzedBoxCandidate(
            candidates = listOf(strangerNear, ownedNear),
            selfId = selfId,
            boxName = "My Dress Box",
            objectProperties = emptyMap(),
            rezTarget = rezTarget,
        )
        assertEquals(2L, byProximity?.localId)

        // Exact name match takes precedence among owned objects.
        val props = mapOf(
            ownedNamedFarId to ObjectPropertiesInfo(
                objectId = ownedNamedFarId,
                name = "my dress box",
                ownerId = selfId,
            ),
        )
        val byName = selectRezzedBoxCandidate(
            candidates = listOf(strangerNear, ownedNear, ownedNamedFar),
            selfId = selfId,
            boxName = "My Dress Box",
            objectProperties = props,
            rezTarget = rezTarget,
        )
        assertEquals(3L, byName?.localId)
    }

    @Test
    fun unpackBoxItemNeverCallsDeleteObjectAndSheetsExposeInWorldUnpackActions() {
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val coordinatorSrc = KotlinPackageSourceLookup.readSymbolSource("viewer-host", "app.linkpoint.viewer", "BoxUnpackCoordinator")
        val unpackBody = hostSrc.substringAfter("fun unpackBoxItem(").substringBefore("fun unpackRezzedObject(")
        val unpackBoxBody = coordinatorSrc.substringAfter("private suspend fun runInventoryBoxUnpack(")
            .substringBefore("private suspend fun takeNoCopyBoxAndCaptureReturnedId(")
        val unpackRezzedBody = coordinatorSrc.substringAfter("private suspend fun runRezzedObjectUnpack(")
            .substringBefore("private suspend fun loadTaskInventory(")
        assertFalse("unpackBoxItem must never call deleteObject", unpackBody.contains("deleteObject"))
        assertFalse("BoxUnpackCoordinator must never call deleteObject directly", coordinatorSrc.contains("deleteObject"))
        val forbiddenRezzedTokens = listOf("discardTemporaryCopy", "deleteObject").filter { unpackRezzedBody.contains(it) }
        assertTrue("runRezzedObjectUnpack must never delete objects: $forbiddenRezzedTokens", forbiddenRezzedTokens.isEmpty())
        assertFalse("Automated box unpack must not expose or call destructive discard", coordinatorSrc.contains("discardTemporaryCopy"))
        val requiredIdentityGuardMarkers = listOf(
            "selectRezzedBoxCandidate",
            "gateway.sceneContext() != rezContext",
            "current.fullId != fullId",
            "owner != rezContext.agentId",
            "gateway.takeObjectIfCurrent(target.localId, fullId, rezContext)",
        ).filterNot { unpackBoxBody.contains(it) }
        assertTrue("runInventoryBoxUnpack missing identity guard markers: $requiredIdentityGuardMarkers", requiredIdentityGuardMarkers.isEmpty())

        val buildSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui") +
            loadPackage("app", "app.linkpoint.viewer.ui")
        val missingBuildMarkers = listOf(
            "world_build_studio_copy_all_to_inventory",
            "contents_copy_to_inventory",
            "contents_copy_item",
            "contents_error_banner",
            "contents_retry",
            "TaskInventoryLoadState.Failed",
        ).filterNot { buildSrc.contains(it) }
        assertTrue("BuildStudio missing markers: $missingBuildMarkers", missingBuildMarkers.isEmpty())

        val worldActionSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val missingWorldActionMarkers = listOf(
            "world_action_unpack",
            "host.unpackRezzedObject(",
            "host.unpackProgress.collectAsStateWithLifecycle()",
            "enabled = !unpackRunning",
        ).filterNot { worldActionSrc.contains(it) }
        assertTrue("WorldActionSheet missing markers: $missingWorldActionMarkers", missingWorldActionMarkers.isEmpty())
    }

    @Test
    fun selectRezzedBoxCandidateMatchesNullOwnerObjectOnceObjectPropertiesConfirmSelfOwner() {
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val otherId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val rezzedFullId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val rezTarget = Vec3(128f, 128f, 30f)

        // Full ObjectUpdate packets leave SimObject.ownerId == null until ObjectProperties arrives.
        val newlyRezzed = SimObject(
            localId = 200L,
            fullId = rezzedFullId,
            ownerId = null,
            position = rezTarget,
        )

        // Before ObjectProperties arrives, ownership is unverified so selector must not match.
        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(newlyRezzed),
                selfId = selfId,
                boxName = "Outfit Box",
                objectProperties = emptyMap(),
                rezTarget = rezTarget,
            ),
        )

        // If ObjectProperties reports another resident as owner, selector must still reject it.
        assertNull(
            selectRezzedBoxCandidate(
                candidates = listOf(newlyRezzed),
                selfId = selfId,
                boxName = "Outfit Box",
                objectProperties = mapOf(
                    rezzedFullId to ObjectPropertiesInfo(
                        objectId = rezzedFullId,
                        name = "Outfit Box",
                        ownerId = otherId,
                    ),
                ),
                rezTarget = rezTarget,
            ),
        )

        // Once ObjectProperties confirms ownerId == selfId, selector matches the box.
        val matched = selectRezzedBoxCandidate(
            candidates = listOf(newlyRezzed),
            selfId = selfId,
            boxName = "Outfit Box",
            objectProperties = mapOf(
                rezzedFullId to ObjectPropertiesInfo(
                    objectId = rezzedFullId,
                    name = "Outfit Box",
                    ownerId = selfId,
                ),
            ),
            rezTarget = rezTarget,
        )
        assertEquals(200L, matched?.localId)
    }

    @Test
    fun unpackLoopsExitEarlyInspectNullOwnerOnceAndGuardUnconfirmedBoxDeletion() {
        val coordinatorSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val unpackBoxBody = coordinatorSrc.substringAfter("private suspend fun runInventoryBoxUnpack(")
            .substringBefore("private suspend fun runRezzedObjectUnpack(")
        val unpackRezzedBody = coordinatorSrc.substringAfter("private suspend fun runRezzedObjectUnpack(")
            .substringBefore("private suspend fun loadTaskInventory(")

        assertFalse("unpackBoxItem must not use return@repeat", unpackBoxBody.contains("return@repeat"))
        assertFalse("unpackRezzedObject must not use return@repeat", unpackRezzedBody.contains("return@repeat"))
        assertTrue("unpackBoxItem must inspect null-owner candidates", unpackBoxBody.contains("obj.ownerId == null"))
        assertTrue("unpackBoxItem must deduplicate inspectObject calls", unpackBoxBody.contains("inspectedLocalIds"))
        assertTrue("unpackBoxItem must populate hasNoCopyContents", unpackBoxBody.contains("hasNoCopyContents"))
        assertTrue(
            "unpackRezzedObject must target receivedItemsOrObjectsFolderId",
            unpackRezzedBody.contains("gateway.receivedItemsOrObjectsFolderId()"),
        )
        val takeUnpackedBoxRef: (ViewerHost, UnpackProgressState.Unconfirmed) -> Unit = ViewerHost::takeUnpackedBox
        assertNotNull("ViewerHost must expose takeUnpackedBox", takeUnpackedBoxRef)

        val shoppingUiSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(shoppingUiSrc.contains("inventory_unpack_banner_take_box"))
        assertTrue(shoppingUiSrc.contains("host.takeUnpackedBox("))
        assertTrue(shoppingUiSrc.contains("inventory_unpack_banner_delete_box"))
        assertTrue(shoppingUiSrc.contains("ConfirmDestructiveDialog("))
        assertTrue(shoppingUiSrc.contains("hasNoCopyContents"))
        assertTrue(shoppingUiSrc.contains("host.deleteUnpackedBox("))

        val infoSrc = loadPackage("app", "app.linkpoint.viewer.ui") + loadPackage("app", "app.linkpoint.viewer.ui")
        // Unpack row is disabled while an unpack is running AND when rez is not
        // permitted; pin the exact combined guard, not just the running half.
        val missingInfoMarkers = listOf(
            "inventory_sheet_unpack_box",
            "val unpackEnabled = !uiState.unpackRunning && uiState.itemEligibility?.canRez == true",
            "enabled = unpackEnabled,",
            "onClick = { onUnpackBox(resolved) },",
        ).filterNot { infoSrc.contains(it) }
        assertTrue(
            "InfoScreens.kt missing expected unpack markers: $missingInfoMarkers",
            missingInfoMarkers.isEmpty(),
        )
    }
}
