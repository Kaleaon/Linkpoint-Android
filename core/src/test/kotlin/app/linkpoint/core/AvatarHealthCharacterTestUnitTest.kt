package app.linkpoint.core

import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.scene.SceneStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class AvatarHealthCharacterTestUnitTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val libRootId = UUID.fromString("00000000-0000-4000-8000-00000000a001")
    private val libClothingId = UUID.fromString("00000000-0000-4000-8000-00000000a002")
    private val initialOutfitsId = UUID.fromString("00000000-0000-4000-8000-00000000a003")
    private val classicCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000a004")
    private val maleStarterId = UUID.fromString("00000000-0000-4000-8000-00000000a010")
    private val femaleStarterId = UUID.fromString("00000000-0000-4000-8000-00000000a011")

    private fun slLibraryState(
        loaded: Set<UUID> = setOf(
            libRootId,
            libClothingId,
            initialOutfitsId,
            classicCategoryId,
            maleStarterId,
            femaleStarterId,
        ),
    ): InventoryState = InventoryState(
        libraryRootId = libRootId,
        folders = mapOf(
            libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
            libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
            initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
            classicCategoryId to InventoryFolder(classicCategoryId, initialOutfitsId, "Classic", -1, 1),
            maleStarterId to InventoryFolder(maleStarterId, classicCategoryId, "Male Shape & Outfit", -1, 1),
            femaleStarterId to InventoryFolder(femaleStarterId, classicCategoryId, "Female Shape & Outfit", -1, 1),
        ),
        loaded = loaded,
    )

    @Test
    fun resolvesExactSecondLifeMaleAndFemaleStarterFolders() {
        val state = slLibraryState()
        assertEquals(maleStarterId, state.resolveCharacterTestStarterFolder(CharacterTestGender.MALE)?.id)
        assertEquals(femaleStarterId, state.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id)
    }

    @Test
    fun resolvesDeterministicOpenSimClassicFallbackAndDoesNotConfuseMaleWithFemale() {
        val femaleClassicId = UUID.fromString("00000000-0000-4000-8000-00000000b001")
        val maleMeshId = UUID.fromString("00000000-0000-4000-8000-00000000b002")
        val maleClassicId = UUID.fromString("00000000-0000-4000-8000-00000000b003")
        val meshCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000b004")

        val openSimState = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                meshCategoryId to InventoryFolder(meshCategoryId, initialOutfitsId, "Mesh Avatars", -1, 1),
                classicCategoryId to InventoryFolder(classicCategoryId, initialOutfitsId, "Classic", -1, 1),
                femaleClassicId to InventoryFolder(femaleClassicId, classicCategoryId, "Ruth Classic Female", -1, 1),
                maleMeshId to InventoryFolder(maleMeshId, meshCategoryId, "Aiden Male Starter", -1, 1),
                maleClassicId to InventoryFolder(maleClassicId, classicCategoryId, "Roth Classic Male", -1, 1),
            ),
            loaded = setOf(
                libRootId,
                libClothingId,
                initialOutfitsId,
                meshCategoryId,
                classicCategoryId,
                femaleClassicId,
                maleMeshId,
                maleClassicId,
            ),
        )

        // Prefers Classic category over Mesh category for deterministic fallback.
        assertEquals(maleClassicId, openSimState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE)?.id)
        assertEquals(femaleClassicId, openSimState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id)

        // When only a female folder exists, MALE must NOT match "female" substring and must return null.
        val femaleOnlyState = openSimState.copy(
            folders = openSimState.folders - maleMeshId - maleClassicId,
        )
        assertNull(femaleOnlyState.resolveCharacterTestStarterFolder(CharacterTestGender.MALE))
        assertNotNull(femaleOnlyState.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE))
    }

    @Test
    fun runCharacterTestFetchesUnloadedLibraryFoldersBacksUpReplacesCofResetsSkeletonAndRebakes() = runTest {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val sourceObjId = UUID.randomUUID()
        val scene = SceneStore()
        scene.applyAvatarAnimation(
            avatarId = agentId,
            animations = listOf(animId),
            animationSources = listOf(sourceObjId),
        )

        var currentInv = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
            ),
            loaded = emptySet(),
        )

        val steps = mutableListOf<String>()
        val fetchedBatches = mutableListOf<List<UUID>>()
        val sentPackets = mutableListOf<Outgoing>()
        var rebaked = false

        val coordinator = AvatarHealthCoordinator(
            scene = scene,
            isConnected = { true },
            agentIdProvider = { agentId },
            sessionIdProvider = { sessionId },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = { sentPackets.add(it) },
            sendAnimations = { steps.add("stop_anims:${it.size}") },
            releaseScriptControls = { steps.add("release_controls") },
            rebakeAvatarTextures = {
                rebaked = true
                steps.add("rebake")
            },
            syncWornAttachments = {},
            logSystem = {},
            inventoryStateProvider = { currentInv },
            fetchInventoryFolders = { ids ->
                fetchedBatches.add(ids.toList())
                currentInv = when {
                    libRootId in ids -> currentInv.copy(
                        folders = currentInv.folders + (libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1)),
                        loaded = currentInv.loaded + libRootId,
                    )

                    libClothingId in ids -> currentInv.copy(
                        folders = currentInv.folders + (initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1)),
                        loaded = currentInv.loaded + libClothingId,
                    )

                    initialOutfitsId in ids -> currentInv.copy(
                        folders = currentInv.folders + (femaleStarterId to InventoryFolder(femaleStarterId, initialOutfitsId, "Female Shape & Outfit", -1, 1)),
                        loaded = currentInv.loaded + initialOutfitsId,
                    )

                    femaleStarterId in ids -> currentInv.copy(
                        loaded = currentInv.loaded + femaleStarterId,
                    )

                    else -> currentInv
                }
            },
            saveCurrentOutfit = { name ->
                steps.add("backup:$name")
                SaveOutfitResult.Success(
                    folderId = UUID.randomUUID(),
                    outfitName = name,
                    linkedItemCount = 6,
                )
            },
            wearOutfitFolder = { folderId, replace, includeGestures ->
                steps.add("wear:$folderId:replace=$replace:gestures=$includeGestures")
                OutfitActionResult.Success(itemCount = 5)
            },
            backupOutfitNameProvider = { "Character Test Backup 2026-12-30 14:00" },
        )

        val result = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = true,
            onResetSkeleton = { steps.add("reset_skeleton") },
        )

        assertTrue(result.success)
        assertTrue(result.rebakedAppearance)
        assertTrue(rebaked)
        assertEquals(4, fetchedBatches.size)
        assertEquals(
            AvatarHealthOutcome.CharacterTestCompleteWithBackup(
                gender = CharacterTestGender.FEMALE,
                starterFolderName = "Female Shape & Outfit",
                backupOutfitName = "Character Test Backup 2026-12-30 14:00",
            ),
            result.outcome,
        )
        assertEquals(
            listOf(
                "stop_anims:1",
                "release_controls",
                "backup:Character Test Backup 2026-12-30 14:00",
                "wear:$femaleStarterId:replace=true:gestures=false",
                "reset_skeleton",
                "rebake",
            ),
            steps,
        )
        assertEquals(1, sentPackets.size)
    }

    @Test
    fun runCharacterTestHandlesNoBackupRlvaBlockedBackupFailedMissingFolderAndOffline() = runTest {
        val scene = SceneStore()
        var connected = true
        var inv = slLibraryState()
        var backupResult: SaveOutfitResult = SaveOutfitResult.Success(UUID.randomUUID(), "Backup", 4)
        var wearResult: OutfitActionResult = OutfitActionResult.Success(itemCount = 4)
        var backupCalls = 0
        var wearCalls = 0
        var skeletonResets = 0
        var rebakes = 0

        val coordinator = AvatarHealthCoordinator(
            scene = scene,
            isConnected = { connected },
            agentIdProvider = { UUID.randomUUID() },
            sessionIdProvider = { UUID.randomUUID() },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = {},
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = { rebakes++ },
            syncWornAttachments = {},
            logSystem = {},
            inventoryStateProvider = { inv },
            saveCurrentOutfit = {
                backupCalls++
                backupResult
            },
            wearOutfitFolder = { _, _, _ ->
                wearCalls++
                wearResult
            },
        )

        // 1. Without backup
        val noBackupRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackup = false,
            onResetSkeleton = { skeletonResets++ },
        )
        assertTrue(noBackupRes.success)
        assertEquals(0, backupCalls)
        assertEquals(1, wearCalls)
        assertEquals(1, skeletonResets)
        assertEquals(1, rebakes)
        assertEquals(
            AvatarHealthOutcome.CharacterTestComplete(CharacterTestGender.MALE, "Male Shape & Outfit"),
            noBackupRes.outcome,
        )

        // 2. RLVa blocked
        wearResult = OutfitActionResult.BlockedByRlva("Outfit locked by @remoutfit=n")
        val rlvaRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackup = false,
            onResetSkeleton = { skeletonResets++ },
        )
        assertFalse(rlvaRes.success)
        assertEquals(1, skeletonResets)
        assertEquals(1, rebakes)
        assertEquals(
            AvatarHealthOutcome.CharacterTestBlockedByRlva("Outfit locked by @remoutfit=n"),
            rlvaRes.outcome,
        )

        // 3. Backup failure aborts before replacing COF
        wearResult = OutfitActionResult.Success(itemCount = 4)
        backupResult = SaveOutfitResult.Failed(SessionNoticeReason.PersonalInventoryNotReady)
        val backupFailRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = true,
            onResetSkeleton = { skeletonResets++ },
        )
        assertFalse(backupFailRes.success)
        assertEquals(1, backupCalls)
        assertEquals(2, wearCalls)
        assertTrue(backupFailRes.outcome is AvatarHealthOutcome.CharacterTestFailed)

        // 4. Missing starter folder does not touch COF or backup
        inv = InventoryState(libraryRootId = libRootId, folders = emptyMap(), loaded = setOf(libRootId))
        val missingRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = true,
            onResetSkeleton = { skeletonResets++ },
        )
        assertFalse(missingRes.success)
        assertEquals(1, backupCalls)
        assertEquals(2, wearCalls)
        assertEquals(
            AvatarHealthOutcome.CharacterTestStarterFolderMissing(CharacterTestGender.FEMALE),
            missingRes.outcome,
        )

        // 5. Offline
        connected = false
        val offlineRes = coordinator.runCharacterTest(
            gender = CharacterTestGender.MALE,
            saveBackup = true,
            onResetSkeleton = { skeletonResets++ },
        )
        assertFalse(offlineRes.success)
        assertTrue(offlineRes.offline)
        assertEquals(AvatarHealthOutcome.Offline, offlineRes.outcome)
    }

    @Test
    fun resolveCharacterTestStarterFolderExcludesUnloadedCategoryFoldersButAllowsProtocolOutfitLeaves() {
        val unloadedCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000c001")
        val protocolOutfitId = UUID.fromString("00000000-0000-4000-8000-00000000c002")

        val stateWithUnloadedCategory = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                unloadedCategoryId to InventoryFolder(unloadedCategoryId, initialOutfitsId, "Female Avatars", -1, 1),
            ),
            loaded = setOf(libRootId, libClothingId, initialOutfitsId),
        )

        // Unloaded non-outfit category folder must NOT match gender tokens.
        assertNull(stateWithUnloadedCategory.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE))

        // Default collectStarterOutfitEntries still projects unloaded folders for the Starter Avatars UI.
        val (_, projectedEntries) = stateWithUnloadedCategory.collectStarterOutfitEntries()
        assertEquals(listOf(unloadedCategoryId), projectedEntries.map { it.folder.id })

        // Protocol outfit folder (typeDefault == 47) qualifies without being in loaded.
        val stateWithProtocolOutfit = stateWithUnloadedCategory.copy(
            folders = stateWithUnloadedCategory.folders + (
                protocolOutfitId to InventoryFolder(protocolOutfitId, initialOutfitsId, "Female Shape & Outfit", 47, 1)
                ),
        )
        assertEquals(
            protocolOutfitId,
            stateWithProtocolOutfit.resolveCharacterTestStarterFolder(CharacterTestGender.FEMALE)?.id,
        )
    }

    @Test
    fun runCharacterTestFetchesNestedClassicCategoryBeforeScoringNonClassicSibling() = runTest {
        val meshCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000d001")
        val femaleMeshId = UUID.fromString("00000000-0000-4000-8000-00000000d002")
        val femaleCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000d003")
        val femaleFantasyId = UUID.fromString("00000000-0000-4000-8000-00000000d004")

        var currentInv = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                meshCategoryId to InventoryFolder(meshCategoryId, initialOutfitsId, "Mesh Avatars", -1, 1),
                femaleMeshId to InventoryFolder(femaleMeshId, meshCategoryId, "Mesh Female Starter", -1, 1),
                femaleCategoryId to InventoryFolder(femaleCategoryId, initialOutfitsId, "Female Fantasy", -1, 1),
                classicCategoryId to InventoryFolder(classicCategoryId, initialOutfitsId, "Classic", -1, 1),
            ),
            loaded = setOf(libRootId, libClothingId, initialOutfitsId, meshCategoryId, femaleMeshId),
        )

        var wornFolderId: UUID? = null
        val fetchedBatches = mutableListOf<List<UUID>>()
        val coordinator = AvatarHealthCoordinator(
            scene = SceneStore(),
            isConnected = { true },
            agentIdProvider = { UUID.randomUUID() },
            sessionIdProvider = { UUID.randomUUID() },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = {},
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = {},
            syncWornAttachments = {},
            logSystem = {},
            inventoryStateProvider = { currentInv },
            fetchInventoryFolders = { ids ->
                fetchedBatches.add(ids.toList())
                var nextFolders = currentInv.folders
                var nextLoaded = currentInv.loaded
                if (femaleCategoryId in ids) {
                    nextFolders = nextFolders + (
                        femaleFantasyId to InventoryFolder(femaleFantasyId, femaleCategoryId, "Female Elf", -1, 1)
                        )
                    nextLoaded = nextLoaded + femaleCategoryId
                }
                if (classicCategoryId in ids) {
                    nextFolders = nextFolders + (
                        femaleStarterId to InventoryFolder(femaleStarterId, classicCategoryId, "Female Shape & Outfit", -1, 1)
                        )
                    nextLoaded = nextLoaded + classicCategoryId
                }
                if (femaleFantasyId in ids) {
                    nextLoaded = nextLoaded + femaleFantasyId
                }
                if (femaleStarterId in ids) {
                    nextLoaded = nextLoaded + femaleStarterId
                }
                currentInv = currentInv.copy(folders = nextFolders, loaded = nextLoaded)
            },
            wearOutfitFolder = { folderId, _, _ ->
                wornFolderId = folderId
                OutfitActionResult.Success(itemCount = 5)
            },
        )

        val result = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = false,
            onResetSkeleton = {},
        )

        assertTrue(result.success)
        assertEquals(femaleStarterId, wornFolderId)
        assertEquals(
            AvatarHealthOutcome.CharacterTestComplete(CharacterTestGender.FEMALE, "Female Shape & Outfit"),
            result.outcome,
        )
        assertEquals(2, fetchedBatches.size)
        assertTrue(classicCategoryId in fetchedBatches[0])
        assertTrue(femaleStarterId in fetchedBatches[1])
    }

    @Test
    fun runCharacterTestTraversesDepthTwoSubfoldersAcrossSixFetchPasses() = runTest {
        val legacySubCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000e001")

        var currentInv = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
            ),
            loaded = emptySet(),
        )

        var wornFolderId: UUID? = null
        val fetchedBatches = mutableListOf<List<UUID>>()
        val coordinator = AvatarHealthCoordinator(
            scene = SceneStore(),
            isConnected = { true },
            agentIdProvider = { UUID.randomUUID() },
            sessionIdProvider = { UUID.randomUUID() },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = {},
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = {},
            syncWornAttachments = {},
            logSystem = {},
            inventoryStateProvider = { currentInv },
            fetchInventoryFolders = { ids ->
                fetchedBatches.add(ids.toList())
                currentInv = when {
                    libRootId in ids -> currentInv.copy(
                        folders = currentInv.folders + (libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1)),
                        loaded = currentInv.loaded + libRootId,
                    )

                    libClothingId in ids -> currentInv.copy(
                        folders = currentInv.folders + (initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1)),
                        loaded = currentInv.loaded + libClothingId,
                    )

                    initialOutfitsId in ids -> currentInv.copy(
                        folders = currentInv.folders + (classicCategoryId to InventoryFolder(classicCategoryId, initialOutfitsId, "Classic", -1, 1)),
                        loaded = currentInv.loaded + initialOutfitsId,
                    )

                    classicCategoryId in ids -> currentInv.copy(
                        folders = currentInv.folders + (legacySubCategoryId to InventoryFolder(legacySubCategoryId, classicCategoryId, "Legacy", -1, 1)),
                        loaded = currentInv.loaded + classicCategoryId,
                    )

                    legacySubCategoryId in ids -> currentInv.copy(
                        folders = currentInv.folders + (femaleStarterId to InventoryFolder(femaleStarterId, legacySubCategoryId, "Female Shape & Outfit", -1, 1)),
                        loaded = currentInv.loaded + legacySubCategoryId,
                    )

                    femaleStarterId in ids -> currentInv.copy(
                        loaded = currentInv.loaded + femaleStarterId,
                    )

                    else -> currentInv
                }
            },
            wearOutfitFolder = { folderId, _, _ ->
                wornFolderId = folderId
                OutfitActionResult.Success(itemCount = 5)
            },
        )

        val result = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = false,
            onResetSkeleton = {},
        )

        assertTrue(result.success)
        assertEquals(femaleStarterId, wornFolderId)
        assertEquals(6, fetchedBatches.size)
        assertEquals(
            listOf(
                listOf(libRootId),
                listOf(libClothingId),
                listOf(initialOutfitsId),
                listOf(classicCategoryId),
                listOf(legacySubCategoryId),
                listOf(femaleStarterId),
            ),
            fetchedBatches,
        )
    }

    @Test
    fun runCharacterTestReturnsMissingInsteadOfEquippingUnloadedCategoryOnFetchFailure() = runTest {
        val femaleCategoryId = UUID.fromString("00000000-0000-4000-8000-00000000f001")

        val currentInv = InventoryState(
            libraryRootId = libRootId,
            folders = mapOf(
                libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                initialOutfitsId to InventoryFolder(initialOutfitsId, libClothingId, "Initial Outfits", -1, 1),
                femaleCategoryId to InventoryFolder(femaleCategoryId, initialOutfitsId, "Female Avatars", -1, 1),
            ),
            loaded = setOf(libRootId, libClothingId, initialOutfitsId),
        )

        var wearCalls = 0
        val coordinator = AvatarHealthCoordinator(
            scene = SceneStore(),
            isConnected = { true },
            agentIdProvider = { UUID.randomUUID() },
            sessionIdProvider = { UUID.randomUUID() },
            scriptControlsProvider = { ScriptControlState() },
            sendPacket = {},
            sendAnimations = {},
            releaseScriptControls = {},
            rebakeAvatarTextures = {},
            syncWornAttachments = {},
            logSystem = {},
            inventoryStateProvider = { currentInv },
            fetchInventoryFolders = { throw IllegalStateException("Simulated fetch failure") },
            wearOutfitFolder = { _, _, _ ->
                wearCalls++
                OutfitActionResult.Success(itemCount = 5)
            },
        )

        val result = coordinator.runCharacterTest(
            gender = CharacterTestGender.FEMALE,
            saveBackup = false,
            onResetSkeleton = {},
        )

        assertFalse(result.success)
        assertEquals(0, wearCalls)
        assertEquals(
            AvatarHealthOutcome.CharacterTestStarterFolderMissing(CharacterTestGender.FEMALE),
            result.outcome,
        )
    }

    @Test
    fun defaultCharacterTestBackupNameFormatsFixedTimestampsAcrossTimezones() {
        val originalTimeZone = TimeZone.getDefault()
        val originalLocale = Locale.getDefault()
        val epochMs = Instant.parse("2026-12-30T14:05:30Z").toEpochMilli()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            Locale.setDefault(Locale.US)
            assertEquals(
                "Character Test Backup 2026-12-30 14:05",
                AvatarHealthCoordinator.defaultCharacterTestBackupName(epochMs),
            )

            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            assertEquals(
                "Character Test Backup 2026-12-30 06:05",
                AvatarHealthCoordinator.defaultCharacterTestBackupName(epochMs),
            )

            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals(
                "Character Test Backup 2026-12-30 23:05",
                AvatarHealthCoordinator.defaultCharacterTestBackupName(epochMs),
            )
        } finally {
            TimeZone.setDefault(originalTimeZone)
            Locale.setDefault(originalLocale)
        }
    }
}
