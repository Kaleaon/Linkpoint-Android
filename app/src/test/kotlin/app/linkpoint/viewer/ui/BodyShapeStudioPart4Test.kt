package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class BodyShapeStudioPart4Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply { isAccessible = true }
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
            val flow = field.get(store) as MutableStateFlow<T>
            flow.value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun composeNonShapeInPlaceUploadFailureRetryReuploadsWithoutRebaking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "My Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val uploadErrorMsg = "Skin asset upload failed before persistence."
        var saveInPlaceCalls = 0
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, _, _, _ ->
                            saveInPlaceCalls++
                            if (saveInPlaceCalls == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveWearableFailed(isCopy = false, detail = uploadErrorMsg),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                            } else {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearable(WearableType.SKIN, "My Skin")),
                                )
                            }
                            UUID.randomUUID()
                        },
                        rebakeAction = {
                            rebakeCalls++
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Initial save must invoke saveWearableInPlaceAction once", 1, saveInPlaceCalls)
            assertTrue(
                "Pre-persistence upload failure must keep skin slot dirty",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry must re-run saveWearableInPlaceAction", 2, saveInPlaceCalls)
            assertEquals("Retry must NOT invoke rebakeAction when persisted = false", 0, rebakeCalls)
            assertFalse(
                "Successful retry must clear skin dirty state",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeNonShapeCopySaveUploadFailureRetryReuploadsSameNameWithoutRebaking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("ffffffff-1111-4111-8111-111111111102")
        val newSkinItemId = UUID.fromString("ffffffff-1111-4111-8111-111111111103")
        val newSkinAssetId = UUID.fromString("ffffffff-1111-4111-8111-111111111104")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "Locked Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Locked Skin")
        val copyNames = mutableListOf<String>()
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> false },
                        canSaveWearableInPlaceOverride = { _, _ -> false },
                        saveWearableAsCopyAction = { _, _, newName, _, _ ->
                            copyNames += newName
                            if (copyNames.size == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveWearableFailed(isCopy = true, detail = "Copy upload failed"),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                                throw java.io.IOException("Copy upload failed")
                            }
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearableCopyBaked("Saved copy")),
                            )
                            WornWearable(WearableType.SKIN, newSkinItemId, newSkinAssetId, newName)
                        },
                        rebakeAction = {
                            rebakeCalls++
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("Locked Skin (Copy)"), copyNames)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must re-run saveWearableAsCopyAction with the same chosenName",
                listOf("Locked Skin (Copy)", "Locked Skin (Copy)"),
                copyNames,
            )
            assertEquals("Retry must NOT invoke rebakeAction when copy upload failed", 0, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeNonShapeCopySavePostUploadFailureRetryRebakesWithoutDuplicatingCopy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "Locked Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Locked Skin")
        val copyNames = mutableListOf<String>()
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> false },
                        canSaveWearableInPlaceOverride = { _, _ -> false },
                        saveWearableAsCopyAction = { _, _, newName, _, _ ->
                            copyNames += newName
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                                        isCopy = true,
                                        detail = "COF sync failed",
                                    ),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            throw java.io.IOException("COF sync failed")
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SyncedToGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf("Locked Skin (Copy)"), copyNames)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must NOT re-run saveWearableAsCopyAction when post-upload failure is persisted",
                listOf("Locked Skin (Copy)"),
                copyNames,
            )
            assertEquals("Retry must invoke rebakeAction once when post-upload copy failure is persisted", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSaveAsNewPrePersistenceAndOfflineRetryReplaysSaveAsNewAndCustomName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("12121212-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("12121212-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("12121212-1111-4111-8111-111111111102")
        val customShapeName = "Studio Custom Copy"
        val modifiableShape = LLWearable.createDefault(WearableType.SHAPE, "Original Modifiable Shape")
        val recordedCalls = mutableListOf<Pair<Boolean, String?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Original Modifiable Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, modifiableShape, wornShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHAPE,
                modifiableShape.withSliderNormalized(heightSpec, 0.78f),
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, heightSpec, 0.78f),
                wornShapeId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, saveAsNew, newName ->
                            recordedCalls += saveAsNew to newName
                            when (recordedCalls.size) {
                                1 -> {
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Failed(
                                            failureReason = AppearanceSyncFailureReason.SaveShapeFailed(
                                                isNewShape = true,
                                                detail = "Transient upload error",
                                            ),
                                            retryable = true,
                                            persisted = false,
                                        ),
                                    )
                                    false
                                }

                                2 -> {
                                    // Simulate an offline/network exception without a persisted upload.
                                    throw java.io.IOException("Offline while uploading shape")
                                }

                                else -> {
                                    setSessionStateFlow(
                                        host.session,
                                        "_wornWearables",
                                        mapOf(
                                            WearableType.SHAPE to listOf(
                                                WornWearable(
                                                    WearableType.SHAPE,
                                                    newShapeId,
                                                    UUID.randomUUID(),
                                                    newName ?: customShapeName,
                                                ),
                                            ),
                                        ),
                                    )
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(
                                            AppearanceSyncSuccessReason.SavedAndEquippedNewShape(customShapeName),
                                        ),
                                    )
                                    true
                                }
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Open Save as New dialog, enter custom name, and confirm.
            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_shape_name_input").performTextReplacement(customShapeName)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(true to customShapeName), recordedCalls)
            assertFalse("syncSaveAsNewPending must be cleared after pre-persistence failure", host.appearanceDraft.state.value.syncSaveAsNewPending)
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // First retry hits offline/IO exception; must still send saveAsNew = true and customShapeName.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(
                listOf(true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // Second retry succeeds and clears stored retry intent.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(
                listOf(true to customShapeName, true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertNull(
                "Successful retry must clear stored shapeSyncRetryRequest",
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabSaveAsNewRetryWorksWhenShapeNotLoadedAndPreservesCustomName() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("34343434-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("34343434-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("34343434-1111-4111-8111-111111111102")
        val customShapeName = "Unloaded Shape Recovery"
        val recordedCalls = mutableListOf<Pair<Boolean, String?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Unloaded Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            // Simulate worn shape failing to load so slotLoadState is not WearableLoadState.Loaded.
            host.appearanceDraft.onWearableLoadFailed(WearableType.SHAPE, "Asset fetch timed out", wornShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.72f, wornShapeId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        saveAndSyncShapeAction = { _, saveAsNew, newName ->
                            recordedCalls += saveAsNew to newName
                            if (recordedCalls.size == 1) {
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Failed(
                                        failureReason = AppearanceSyncFailureReason.SaveShapeFailed(
                                            isNewShape = true,
                                            detail = "Upload failed before persistence",
                                        ),
                                        retryable = true,
                                        persisted = false,
                                    ),
                                )
                                false
                            } else {
                                setSessionStateFlow(
                                    host.session,
                                    "_wornWearables",
                                    mapOf(
                                        WearableType.SHAPE to listOf(
                                            WornWearable(
                                                WearableType.SHAPE,
                                                newShapeId,
                                                UUID.randomUUID(),
                                                newName ?: customShapeName,
                                            ),
                                        ),
                                    ),
                                )
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Succeeded(
                                        AppearanceSyncSuccessReason.SavedAndEquippedNewShape(customShapeName),
                                    ),
                                )
                                true
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Confirm Save as New dialog with custom name.
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_shape_name_input").performTextReplacement(customShapeName)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(true to customShapeName), recordedCalls)
            assertEquals(
                ShapeSyncRetryRequest(saveAsNew = true, newShapeName = customShapeName),
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )

            // Retry must replay saveAsNew = true with customShapeName even though slotLoadState is LoadFailed.
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(
                "Retry must invoke saveAndSyncShapeAction with saveAsNew = true and original custom name",
                listOf(true to customShapeName, true to customShapeName),
                recordedCalls,
            )
            assertNull(
                "Successful retry must clear stored shapeSyncRetryRequest",
                host.appearanceDraft.state.value.shapeSyncRetryRequest,
            )
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun slotScopedInvalidationPreservesUnrelatedShapeDraftAndUndoHistory() {
        val selfId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shirtId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSpec = VisualParams.slidersFor(WearableType.SHIRT).first()

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[shirtSpec.paramIndex] = 90.toByte()
        }
        val reportedDirtySlots = mutableListOf<Set<WearableType>>()
        var sessionDirtySlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionDirtySlots = { slots ->
                sessionDirtySlots = slots
                val _ = reportedDirtySlots.add(slots)
            },
            getSessionDirtySlots = { sessionDirtySlots },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "My Shirt")
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
        controller.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtId)

        // Edit SHAPE (recording undo history) and edit SHIRT.
        val _ = controller.onSliderCommitted(heightSpec, 0.85f, itemId = shapeId)
        val editedHeightByte = controller.state.value.params[heightSpec.paramIndex]
        val _ = controller.onSliderCommitted(shirtSpec, 0.90f, itemId = shirtId)
        assertTrue(controller.canUndo.value)
        assertEquals(setOf(WearableType.SHAPE, WearableType.SHIRT), sessionDirtySlots)

        // Invalidating SHIRT must drop SHIRT draft/load state and restore SHIRT params to baseline
        // without wiping SHAPE edits or SHAPE undo history.
        sessionDirtySlots = setOf(WearableType.SHAPE)
        controller.invalidateSlots(slots = setOf(WearableType.SHIRT), selfId = selfId, appearance = null)

        val afterShirtInvalidation = controller.state.value
        assertNull("SHIRT load state must be dropped", afterShirtInvalidation.loadStateFor(WearableType.SHIRT, shirtId))
        assertFalse("SHIRT must no longer be dirty", afterShirtInvalidation.hasDirtyLayerInSlot(WearableType.SHIRT))
        assertTrue("SHAPE must remain dirty", afterShirtInvalidation.hasDirtyLayerInSlot(WearableType.SHAPE))
        assertEquals("SHAPE edited height must survive SHIRT invalidation", editedHeightByte, afterShirtInvalidation.params[heightSpec.paramIndex])
        assertEquals("SHIRT param must revert to baseline", afterShirtInvalidation.baselineParams!![shirtSpec.paramIndex], afterShirtInvalidation.params[shirtSpec.paramIndex])
        assertTrue("SHAPE undo history must survive SHIRT invalidation", afterShirtInvalidation.canUndo)
        assertEquals(setOf(WearableType.SHAPE), sessionDirtySlots)

        // Invalidating SHAPE must clear SHAPE draft, dirty state, and undo/redo history.
        sessionDirtySlots = emptySet()
        controller.invalidateSlots(slots = setOf(WearableType.SHAPE), selfId = selfId, appearance = null)
        val afterShapeInvalidation = controller.state.value
        assertNull("SHAPE load state must be dropped", afterShapeInvalidation.loadStateFor(WearableType.SHAPE, shapeId))
        assertFalse("SHAPE must no longer be dirty", afterShapeInvalidation.hasAnyDirty)
        assertFalse("SHAPE undo stack must be cleared", afterShapeInvalidation.canUndo)
        assertFalse("SHAPE redo stack must be cleared", afterShapeInvalidation.canRedo)
    }

    @Test
    fun stackableClothingLayerInvalidationKeepsRemainingDirtySiblingAndSyncsSessionDirtySlots() {
        val selfId = UUID.randomUUID()
        val shapeId = UUID.randomUUID()
        val shirtAId = UUID.randomUUID()
        val shirtBId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT)
        val shirtSpecA = shirtSliders[0]
        val shirtSpecB = shirtSliders.getOrElse(1) { shirtSliders[0] }

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 120.toByte()
            it[shirtSpecA.paramIndex] = 80.toByte()
            it[shirtSpecB.paramIndex] = 90.toByte()
        }
        var sessionDirtySlots: Set<WearableType> = emptySet()
        val controller = AppearanceDraftController(
            setSessionDirtySlots = { slots -> sessionDirtySlots = slots },
            getSessionDirtySlots = { sessionDirtySlots },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
        val shirtA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)
        val shirtB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)

        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtA, shirtAId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, shirtBId)

        val _ = controller.onSliderCommitted(heightSpec, 0.80f, itemId = shapeId)
        val editedHeightByte = controller.state.value.params[heightSpec.paramIndex]
        val _ = controller.onSliderCommitted(shirtSpecA, 0.95f, itemId = shirtAId)
        val _ = controller.onSliderCommitted(shirtSpecB, 0.10f, itemId = shirtBId)
        val editedShirtBByte = controller.state.value.params[shirtSpecB.paramIndex]
        assertEquals(setOf(WearableType.SHAPE, WearableType.SHIRT), sessionDirtySlots)

        // Simulate ViewerSession clearing SHIRT on removing shirtA while shirtB remains worn and dirty.
        sessionDirtySlots = setOf(WearableType.SHAPE)
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtAId),
        )

        val next = controller.state.value
        assertNull("Removed shirtA load state must be dropped", next.loadStateFor(WearableType.SHIRT, shirtAId))
        assertFalse("Removed shirtA must not remain dirty", next.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertTrue("Remaining shirtB must stay dirty", next.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertTrue("Unrelated SHAPE must stay dirty", next.isSlotDirty(WearableType.SHAPE, shapeId))
        assertEquals("SHAPE edit must be preserved", editedHeightByte, next.params[heightSpec.paramIndex])
        assertEquals("Remaining shirtB edit must be preserved", editedShirtBByte, next.params[shirtSpecB.paramIndex])
        if (shirtSpecA.paramIndex != shirtSpecB.paramIndex) {
            assertEquals(
                "Removed shirtA stale byte must not remain in params",
                80.toByte(),
                next.params[shirtSpecA.paramIndex],
            )
        }
        assertEquals(
            "AppearanceDraftController must re-sync session dirtyAppearanceSlots with remaining dirty SHIRT layer",
            setOf(WearableType.SHAPE, WearableType.SHIRT),
            sessionDirtySlots,
        )
    }

    @Test
    fun partialAppearanceUpdateRefreshesCleanSlotsWhilePreservingDirtySlotAndBaseline() {
        val avatarId = UUID.randomUUID()
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val shirtIdx = VisualParams.wireIndicesFor(WearableType.SHIRT).first()

        val initialParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 128.toByte()
            it[shirtIdx] = 100.toByte()
        }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(avatarId = avatarId, visualParams = initialParams, revision = 1L),
        )
        state = state.onSliderCommitted(heightSpec, 0.90f)
        val editedHeightByte = state.params[heightSpec.paramIndex]

        // Incoming revision updates both SHAPE and SHIRT; SHAPE is dirty while SHIRT is clean.
        val incomingParams = VisualParams.defaultParams().also {
            it[heightSpec.paramIndex] = 55.toByte()
            it[shirtIdx] = 195.toByte()
        }
        state = state.onAppearanceUpdate(
            AvatarAppearanceState(avatarId = avatarId, visualParams = incomingParams, revision = 2L),
        )

        val baseline = state.baselineParams!!
        assertEquals("Dirty SHAPE param must be preserved", editedHeightByte, state.params[heightSpec.paramIndex])
        assertEquals("Dirty SHAPE pre-edit baseline must be preserved", 128.toByte(), baseline[heightSpec.paramIndex])
        assertEquals("Clean SHIRT param must refresh from incoming appearance", 195.toByte(), state.params[shirtIdx])
        assertEquals("Clean SHIRT baseline must refresh from incoming appearance", 195.toByte(), baseline[shirtIdx])
        assertEquals(2L, state.lastAppearanceRevision)

        // Reverting SHAPE restores SHAPE to 128 while keeping the refreshed SHIRT byte (195).
        val reverted = state.onRevert()
        assertEquals(128.toByte(), reverted.params[heightSpec.paramIndex])
        assertEquals(195.toByte(), reverted.params[shirtIdx])
    }

    @Test
    fun stackableOnWearableSavedExplicitNullNewItemIdPreservesItemKeyAndDirtySibling() {
        val shirtLayerA = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111101")
        val shirtLayerB = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111102")
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT).filter { it.paramIndex >= 0 }
        val sleeveSpec = shirtSliders[0]
        val bottomSpec = shirtSliders[1]

        val baseShirtA = LLWearable.createDefault(WearableType.SHIRT, name = "Shirt A")
            .withSliderNormalized(sleeveSpec, 0.25f)
        val baseShirtB = LLWearable.createDefault(WearableType.SHIRT, name = "Shirt B")
            .withSliderNormalized(bottomSpec, 0.70f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SHIRT, baseShirtA, shirtLayerA)
            .onWearableLoaded(WearableType.SHIRT, baseShirtB, shirtLayerB)

        val editedA = baseShirtA.withSliderNormalized(sleeveSpec, 0.85f)
        val paramsAfterA = VisualParams.writeSlider(state.params, sleeveSpec, 0.85f)
        state = state.onWearableEdited(WearableType.SHIRT, editedA, paramsAfterA, shirtLayerA)

        val editedB = baseShirtB.withSliderNormalized(bottomSpec, 0.15f)
        val paramsAfterB = VisualParams.writeSlider(state.params, bottomSpec, 0.15f)
        state = state.onWearableEdited(WearableType.SHIRT, editedB, paramsAfterB, shirtLayerB)

        val afterSave = state.onWearableSaved(
            slot = WearableType.SHIRT,
            savedWearable = editedA,
            itemId = shirtLayerA,
            newItemId = null,
        )

        assertEquals(
            WearableLoadState.Loaded(editedA),
            afterSave.loadStateFor(WearableType.SHIRT, shirtLayerA),
        )
        assertEquals(editedA, afterSave.activeWearableFor(WearableType.SHIRT, shirtLayerA))
        assertFalse(afterSave.isSlotDirty(WearableType.SHIRT, shirtLayerA))
        assertNull(afterSave.loadStateFor(WearableType.SHIRT, null))
        assertNull(afterSave.activeWearableFor(WearableType.SHIRT, null))
        assertEquals(
            WearableLoadState.Loaded(baseShirtB),
            afterSave.loadStateFor(WearableType.SHIRT, shirtLayerB),
        )
        assertEquals(editedB, afterSave.activeWearableFor(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterSave.isSlotDirty(WearableType.SHIRT, shirtLayerB))
        assertTrue(afterSave.hasAnyDirty)
    }

    @Test
    fun stackableOnWearableSavedDistinctNewItemIdMigratesKeyWhilePreservingDirtySibling() {
        val tattooLayerA = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222201")
        val tattooLayerB = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222202")
        val tattooCopyA = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222203")

        val baseTattooA = LLWearable.createDefault(WearableType.TATTOO, name = "Tattoo A")
        val baseTattooB = LLWearable.createDefault(WearableType.TATTOO, name = "Tattoo B")
        val editedA = baseTattooA.withTexture(14, UUID.fromString("cccccccc-3333-4333-8333-333333333301"))
        val editedB = baseTattooB.withTexture(14, UUID.fromString("cccccccc-3333-4333-8333-333333333302"))
        val savedCopyA = editedA.copy(name = "Tattoo A Copy")

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.TATTOO, baseTattooA, tattooLayerA)
            .onWearableLoaded(WearableType.TATTOO, baseTattooB, tattooLayerB)
        state = state.onWearableEdited(WearableType.TATTOO, editedA, state.params, tattooLayerA)
        state = state.onWearableEdited(WearableType.TATTOO, editedB, state.params, tattooLayerB)

        val afterCopySave = state.onWearableSaved(
            slot = WearableType.TATTOO,
            savedWearable = savedCopyA,
            itemId = tattooLayerA,
            newItemId = tattooCopyA,
        )

        assertNull(afterCopySave.loadStateFor(WearableType.TATTOO, tattooLayerA))
        assertNull(afterCopySave.activeWearableFor(WearableType.TATTOO, tattooLayerA))
        assertFalse(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooLayerA))
        assertEquals(
            WearableLoadState.Loaded(savedCopyA),
            afterCopySave.loadStateFor(WearableType.TATTOO, tattooCopyA),
        )
        assertEquals(savedCopyA, afterCopySave.activeWearableFor(WearableType.TATTOO, tattooCopyA))
        assertFalse(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooCopyA))
        assertEquals(
            WearableLoadState.Loaded(baseTattooB),
            afterCopySave.loadStateFor(WearableType.TATTOO, tattooLayerB),
        )
        assertEquals(editedB, afterCopySave.activeWearableFor(WearableType.TATTOO, tattooLayerB))
        assertTrue(afterCopySave.isSlotDirty(WearableType.TATTOO, tattooLayerB))
    }

    @Test
    fun nonStackableOnWearableSavedWithNullItemIdsPreservesFallbackBehavior() {
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, name = "Base Skin")
            .withSliderNormalized(skinSpec, 0.30f)
        val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.75f)

        var state = BodyShapeEditorState.initial(null)
            .onWearableLoaded(WearableType.SKIN, baseSkin, itemId = null)
        val editedParams = VisualParams.writeSlider(state.params, skinSpec, 0.75f)
        state = state.onWearableEdited(WearableType.SKIN, editedSkin, editedParams, itemId = null)

        val afterSave = state.onWearableSaved(
            slot = WearableType.SKIN,
            savedWearable = editedSkin,
            itemId = null,
            newItemId = null,
        )

        assertEquals(WearableLoadState.Loaded(editedSkin), afterSave.loadStateFor(WearableType.SKIN, null))
        assertEquals(editedSkin, afterSave.activeWearableFor(WearableType.SKIN, null))
        assertFalse(afterSave.isSlotDirty(WearableType.SKIN, null))
        assertFalse(afterSave.hasAnyDirty)
    }

    @Test
    fun appearanceDraftControllerSyncsLayerScopedDirtyKeysAndPreservesSiblingDrafts() {
        val selfId = UUID.randomUUID()
        val shirtAId = UUID.randomUUID()
        val shirtBId = UUID.randomUUID()
        val shirtCId = UUID.randomUUID()
        val copiedShirtBId = UUID.randomUUID()
        val shirtSliders = VisualParams.slidersFor(WearableType.SHIRT)
        val shirtSpecA = shirtSliders[0]
        val shirtSpecB = shirtSliders.getOrElse(1) { shirtSliders[0] }

        val initialParams = VisualParams.defaultParams().also {
            it[shirtSpecA.paramIndex] = 80.toByte()
            it[shirtSpecB.paramIndex] = 90.toByte()
        }
        var sessionDirtyLayers: Set<Pair<WearableType, UUID?>> = emptySet()
        val reportedLayerSets = mutableListOf<Set<Pair<WearableType, UUID?>>>()
        val controller = AppearanceDraftController(
            setSessionDirtyLayers = { layers ->
                sessionDirtyLayers = layers
                val _ = reportedLayerSets.add(layers)
            },
            getSessionDirtyLayers = { sessionDirtyLayers },
        )
        controller.bindSelfId(
            selfId = selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val shirtA = LLWearable.createDefault(WearableType.SHIRT, "Shirt A")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)
        val shirtB = LLWearable.createDefault(WearableType.SHIRT, "Shirt B")
            .withSliderNormalized(shirtSpecA, 80f / 255f)
            .withSliderNormalized(shirtSpecB, 90f / 255f)

        controller.onWearableLoaded(WearableType.SHIRT, shirtA, shirtAId)
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, shirtBId)
        val _ = controller.onSliderCommitted(shirtSpecA, 0.92f, itemId = shirtAId)
        val editedShirtADraft = controller.state.value.draftWearables[WearableType.SHIRT to shirtAId]
        val _ = controller.onSliderCommitted(shirtSpecB, 0.12f, itemId = shirtBId)
        val editedShirtBDraft = controller.state.value.draftWearables[WearableType.SHIRT to shirtBId]
        val editedShirtBByte = controller.state.value.params[shirtSpecB.paramIndex]

        assertEquals(
            setOf(WearableType.SHIRT to shirtAId, WearableType.SHIRT to shirtBId),
            sessionDirtyLayers,
        )

        // Additive wear of shirtC emits item-scoped invalidation for shirtCId only;
        // both untouched sibling drafts (shirtA, shirtB) and session dirty layers stay intact.
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtCId),
        )
        val afterAdditive = controller.state.value
        assertTrue("shirtA must remain dirty after additive wear of shirtC", afterAdditive.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertTrue("shirtB must remain dirty after additive wear of shirtC", afterAdditive.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertNotNull("shirtA load state must survive additive wear", afterAdditive.loadStateFor(WearableType.SHIRT, shirtAId))
        assertNotNull("shirtB load state must survive additive wear", afterAdditive.loadStateFor(WearableType.SHIRT, shirtBId))
        assertEquals("shirtA draft wearable must survive additive wear", editedShirtADraft, afterAdditive.draftWearables[WearableType.SHIRT to shirtAId])
        assertEquals("shirtB draft wearable must survive additive wear", editedShirtBDraft, afterAdditive.draftWearables[WearableType.SHIRT to shirtBId])
        assertEquals(editedShirtBByte, afterAdditive.params[shirtSpecB.paramIndex])
        assertEquals(
            setOf(WearableType.SHIRT to shirtAId, WearableType.SHIRT to shirtBId),
            sessionDirtyLayers,
        )

        // Saving shirtB as copy drops only shirtB from dirty layers while keeping shirtA dirty.
        controller.onWearableSaved(
            slot = WearableType.SHIRT,
            savedWearable = shirtB,
            itemId = shirtBId,
            newItemId = copiedShirtBId,
        )
        assertEquals(setOf(WearableType.SHIRT to shirtAId), sessionDirtyLayers)
        assertTrue(controller.state.value.isSlotDirty(WearableType.SHIRT, shirtAId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHIRT, shirtBId))
        assertFalse(controller.state.value.isSlotDirty(WearableType.SHIRT, copiedShirtBId))

        // Legacy (slot, null) dirty entry is dropped cleanly when item-scoped invalidation arrives.
        controller.onWearableLoaded(WearableType.SHIRT, shirtB, itemId = null)
        val _ = controller.onSliderCommitted(shirtSpecB, 0.30f, itemId = null)
        assertTrue(WearableType.SHIRT to null in sessionDirtyLayers)
        controller.invalidateSlots(
            slots = setOf(WearableType.SHIRT),
            selfId = selfId,
            appearance = null,
            itemIds = setOf(shirtCId),
        )
        assertFalse("Legacy (SHIRT, null) entry must drop on item-scoped invalidation", WearableType.SHIRT to null in sessionDirtyLayers)
        assertEquals(setOf(WearableType.SHIRT to shirtAId), sessionDirtyLayers)
    }

    @Test
    fun composeAppearanceEditorTabRefetchesEvictedActiveSlotAndPreservesServerUpdatesOnInPlaceSave() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val avatarId = selfId ?: UUID.fromString("88888888-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("88888888-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val torsoSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_TORSO_LENGTH }

        val initialParams = VisualParams.writeSlider(
            VisualParams.writeSlider(VisualParams.defaultParams(), heightSpec, 0.50f),
            torsoSpec,
            0.50f,
        )
        val updatedServerParams = VisualParams.writeSlider(
            VisualParams.writeSlider(initialParams, heightSpec, 0.80f),
            torsoSpec,
            0.20f,
        )
        val shapeV1 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v1")
            .withSliderNormalized(heightSpec, 0.50f)
            .withSliderNormalized(torsoSpec, 0.50f)
        val shapeV2 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v2")
            .withSliderNormalized(heightSpec, 0.80f)
            .withSliderNormalized(torsoSpec, 0.20f)

        var currentServerShape = shapeV1
        val fetchedCalls = mutableListOf<Pair<WearableType, UUID?>>()
        var savedWearable: LLWearable? = null

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Server Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        fetchWornWearableAction = { slot, itemId ->
                            fetchedCalls += slot to itemId
                            currentServerShape
                        },
                        saveWearableInPlaceAction = { _, wearable, _, _ ->
                            savedWearable = wearable
                            UUID.fromString("88888888-1111-4111-8111-111111111199")
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            assertEquals(listOf(WearableType.SHAPE to wornShapeId), fetchedCalls)
            assertEquals(shapeV1, host.appearanceDraft.state.value.activeWearableFor(WearableType.SHAPE, wornShapeId))

            // Server save echo with new revision and identical slot bytes must NOT trigger a re-fetch.
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams.copyOf(),
                    revision = 2L,
                ),
            )
            composeRule.waitForIdle()
            assertEquals("Identical slot bytes must not trigger redundant wearable fetch", 1, fetchedCalls.size)
            assertEquals(0L, host.appearanceDraft.state.value.wearableInvalidationRevision)

            // External server update changes SHAPE visualParams: stale cache evicts and AppearanceEditorTab re-fetches shapeV2.
            currentServerShape = shapeV2
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = updatedServerParams,
                    revision = 3L,
                ),
            )
            composeRule.waitForIdle()

            assertEquals(
                "Evicted active SHAPE slot must trigger a second fetch",
                listOf(WearableType.SHAPE to wornShapeId, WearableType.SHAPE to wornShapeId),
                fetchedCalls,
            )
            val reloadedState = host.appearanceDraft.state.value
            val reloadedWearable = reloadedState.activeWearableFor(WearableType.SHAPE, wornShapeId)
            assertEquals(shapeV2, reloadedWearable)
            assertEquals(
                "AppearanceEditorTab slider value must match BodyShapeStudio params after reload",
                VisualParams.readSlider(reloadedState.params, heightSpec),
                BodyShapeEditorLogic.resolveSliderNormalized(reloadedWearable, reloadedState.params, heightSpec),
                0.01f,
            )
            assertEquals(
                "AppearanceEditorTab torso slider must reflect server update",
                VisualParams.readSlider(reloadedState.params, torsoSpec),
                BodyShapeEditorLogic.resolveSliderNormalized(reloadedWearable, reloadedState.params, torsoSpec),
                0.01f,
            )

            // User edits ONLY height and saves in-place: uploaded wearable must preserve the server-updated torso parameter.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.92f, wornShapeId)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val uploaded = savedWearable
            assertNotNull("In-place save must upload the edited wearable", uploaded)
            assertEquals(
                "Uploaded wearable must contain the user's height edit",
                0.92f,
                uploaded!!.readSliderNormalizedOrNull(heightSpec)!!,
                0.01f,
            )
            assertEquals(
                "Uploaded wearable must preserve server-updated torso parameter instead of reverting to stale 0.50",
                0.20f,
                uploaded.readSliderNormalizedOrNull(torsoSpec)!!,
                0.01f,
            )
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabDoesNotRefetchActiveSlotWhenUnrelatedCleanSlotEvicts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val avatarId = selfId ?: UUID.fromString("99999999-1111-4111-8111-111111111100")
        val wornShapeId = UUID.fromString("99999999-1111-4111-8111-111111111101")
        val wornSkinId = UUID.fromString("99999999-1111-4111-8111-111111111102")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }

        val initialParams = VisualParams.writeSlider(VisualParams.defaultParams(), skinSpec, 0.30f)
        val updatedSkinOnlyParams = VisualParams.writeSlider(initialParams, skinSpec, 0.85f)
        val shapeV1 = LLWearable.createDefault(WearableType.SHAPE, "Server Shape v1")
        val skinV1 = LLWearable.createDefault(WearableType.SKIN, "Server Skin v1")
            .withSliderNormalized(skinSpec, 0.30f)
        val fetchedCalls = mutableListOf<Pair<WearableType, UUID?>>()

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, wornShapeId, UUID.randomUUID(), "Server Shape")),
                    WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, wornSkinId, UUID.randomUUID(), "Server Skin")),
                ),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = initialParams,
                    revision = 1L,
                ),
            )
            // Pre-cache clean SKIN wearable while SHAPE is the selected slot in AppearanceEditorTab.
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, skinV1, wornSkinId)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        fetchWornWearableAction = { slot, itemId ->
                            fetchedCalls += slot to itemId
                            if (slot == WearableType.SHAPE) shapeV1 else skinV1
                        },
                    )
                }
            }
            composeRule.waitForIdle()
            assertEquals(listOf(WearableType.SHAPE to wornShapeId), fetchedCalls)

            // Appearance update changes ONLY SKIN bytes: SKIN is evicted, wearableInvalidationRevision increments,
            // but active SHAPE slot stays Loaded and must NOT be spuriously re-fetched.
            host.appearanceDraft.onAppearanceUpdate(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = avatarId,
                    visualParams = updatedSkinOnlyParams,
                    revision = 2L,
                ),
            )
            composeRule.waitForIdle()

            val stateAfter = host.appearanceDraft.state.value
            assertEquals(1L, stateAfter.wearableInvalidationRevision)
            assertNull("Changed clean SKIN slot must be evicted", stateAfter.loadStateFor(WearableType.SKIN, wornSkinId))
            assertEquals(WearableLoadState.Loaded(shapeV1), stateAfter.loadStateFor(WearableType.SHAPE, wornShapeId))
            assertEquals("Evicting unrelated SKIN slot must not re-fetch active SHAPE slot", 1, fetchedCalls.size)
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeCachedLayerChipSwitchRefreshesParamsAndLiveScenePreviewImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("eeeeeeee-4444-4444-8444-111111111101")
        val shapeItemId = UUID.fromString("eeeeeeee-4444-4444-8444-111111111102")
        val shirtLayer0Id = UUID.fromString("eeeeeeee-4444-4444-8444-111111111103")
        val shirtLayer1Id = UUID.fromString("eeeeeeee-4444-4444-8444-111111111104")
        val sleeveSpec = VisualParams.slidersFor(WearableType.SHIRT).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SHIRT to listOf(
                WornWearable(WearableType.SHIRT, shirtLayer0Id, UUID.randomUUID(), "Inner Tee"),
                WornWearable(WearableType.SHIRT, shirtLayer1Id, UUID.randomUUID(), "Outer Shirt"),
            ),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val previousSelfId = selfIdField.get(host.session) as UUID?
        try {
            selfIdField.set(host.session, avatarId)
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val baseShirt0 = LLWearable.createDefault(WearableType.SHIRT, "Inner Tee")
                .withSliderNormalized(sleeveSpec, 0.20f)
            val baseShirt1 = LLWearable.createDefault(WearableType.SHIRT, "Outer Shirt")
                .withSliderNormalized(sleeveSpec, 0.50f)
            val editedShirt0 = baseShirt0.withSliderNormalized(sleeveSpec, 0.12f)
            val editedShirt1 = baseShirt1.withSliderNormalized(sleeveSpec, 0.88f)
            val expectedLayer0Byte = editedShirt0.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]
            val expectedLayer1Byte = editedShirt1.applyToVisualParams(VisualParams.defaultParams())[sleeveSpec.paramIndex]

            val _ = host.session.scene.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = baseShirt1.applyToVisualParams(VisualParams.defaultParams()),
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
            )
            host.appearanceDraft.reset(
                selfId = avatarId,
                appearance = host.session.scene.avatarAppearance(avatarId),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
            val wornOrder = listOf<UUID?>(shirtLayer0Id, shirtLayer1Id)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt0, shirtLayer0Id, wornOrder)
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt1, shirtLayer1Id, wornOrder)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt0,
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, sleeveSpec, 0.12f),
                shirtLayer0Id,
            )
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                editedShirt1,
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, sleeveSpec, 0.88f),
                shirtLayer1Id,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT slot (defaults to last layer, Layer 1).
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            // Tap cached Layer 0 chip -> params and live SceneStore preview refresh immediately without slider move.
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_0").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping cached Layer 0 chip must update BodyShapeEditorState.params immediately",
                expectedLayer0Byte,
                host.appearanceDraft.state.value.params[sleeveSpec.paramIndex],
            )
            assertEquals(
                "Tapping cached Layer 0 chip must push previewParams to SceneStore immediately",
                expectedLayer0Byte,
                host.session.scene.avatarAppearance(avatarId)!!.visualParams[sleeveSpec.paramIndex],
            )

            // Tap cached Layer 1 chip -> params and live SceneStore preview switch immediately to Layer 1.
            val _ = composeRule.onNodeWithTag("appearance_layer_shirt_1").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Tapping cached Layer 1 chip must update BodyShapeEditorState.params immediately",
                expectedLayer1Byte,
                host.appearanceDraft.state.value.params[sleeveSpec.paramIndex],
            )
            assertEquals(
                "Tapping cached Layer 1 chip must push previewParams to SceneStore immediately",
                expectedLayer1Byte,
                host.session.scene.avatarAppearance(avatarId)!!.visualParams[sleeveSpec.paramIndex],
            )
        } finally {
            selfIdField.set(host.session, previousSelfId)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = previousSelfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun reconnectDoesNotPushSavedNonZeroHoverHeightAndSyncsAuthoritativeServerUpdatesToPrefs() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("hover_height_reconnect_sync_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555566")
        val seedUrl = "https://198.51.100.42/caps/seed"
        val agentPrefsUrl = "https://198.51.100.42/caps/agent-prefs"
        val activitySignal = TestSignal()
        val agentPreferencesHoverPosts = CopyOnWriteArrayList<Double>()
        val agentSetAppearanceCount = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == seedUrl) {
                    val caps = mapOf("AgentPreferences" to agentPrefsUrl)
                    activitySignal.signal()
                    return HttpResponse(200, Llsd.toXml(caps).toByteArray())
                }
                if (url == agentPrefsUrl) {
                    val parsed = Llsd.parseXml(body).asLlsdMap().orEmpty()
                    (parsed["hover_height"] as? Number)?.toDouble()?.let {
                        agentPreferencesHoverPosts += it
                    }
                    activitySignal.signal()
                    return HttpResponse(200, Llsd.toXml(mapOf("ok" to true)).toByteArray())
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val sim = object : AutoCloseable {
            val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }

            @Volatile var running = true

            @Volatile var client: SocketAddress? = null
            var seq = 0

            val thread = Thread {
                val buf = ByteArray(4096)
                while (running) {
                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(dp)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        return@Thread
                    }
                    client = dp.socketAddress
                    val pkt = PacketCodec.decode(buf, dp.length)
                    if (pkt.reliable) send(Messages.packetAck(listOf(pkt.sequence)))
                    when (pkt.messageId) {
                        Msg.CompleteAgentMovement -> {
                            send(
                                Outgoing(
                                    Msg.AgentMovementComplete,
                                    WireWriter()
                                        .uuid(agentId)
                                        .uuid(UUID.randomUUID())
                                        .vec3(128f, 128f, 30f)
                                        .vec3(1f, 0f, 0f)
                                        .u64((1000L * 256 shl 32) or (1001L * 256))
                                        .u32(0)
                                        .u16(0)
                                        .toByteArray(),
                                    true,
                                ),
                            )
                        }

                        Msg.AgentSetAppearance -> {
                            agentSetAppearanceCount.incrementAndGet()
                            activitySignal.signal()
                        }

                        Msg.LogoutRequest -> {
                            send(
                                Outgoing(
                                    Msg.LogoutReply,
                                    WireWriter().uuid(agentId).uuid(UUID.randomUUID()).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                    true,
                                ),
                            )
                        }
                    }
                    activitySignal.signal()
                }
            }.apply {
                isDaemon = true
                start()
            }

            fun send(out: Outgoing) {
                val dest = client ?: return
                val encoded = PacketCodec.encode(++seq, if (out.reliable) PacketFlags.RELIABLE else 0, out.id, out.body)
                val _ = runCatching { socket.send(DatagramPacket(encoded, encoded.size, dest)) }
            }

            fun injectAvatarAppearance(cofVersion: Int, hoverZ: Float) {
                val w = WireWriter()
                    .uuid(agentId)
                    .u8(0) // IsTrial
                    .bin2(ByteArray(0)) // TextureEntry
                    .u8(0) // VisualParam count
                    .u8(1) // AppearanceData count
                    .u8(1) // AppearanceVersion
                    .u32(cofVersion.toLong()) // CofVersion
                    .u32(0L) // Flags
                    .u8(1) // AppearanceHover count
                    .vec3(0f, 0f, hoverZ)
                send(Outgoing(Msg.AvatarAppearance, w.toByteArray(), reliable = false))
            }

            override fun close() {
                running = false
                socket.close()
                thread.join(1_000)
            }
        }

        // Pre-populate stale non-zero hover height in Prefs before connecting.
        prefs.setAvatarHoverHeight(agentId, 0.75f)
        assertEquals(0.75f, prefs.avatarHoverHeight(agentId), 1e-4f)

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = http,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            networkMonitorOverride = BasicNetworkMonitor(initialOnline = true),
        )
        try {
            val login = LoginResult(
                agentId = agentId.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 88,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = seedUrl,
                firstName = "Hover",
                lastName = "Tester",
                regionX = 1000,
                regionY = 1001,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            )
            host.session.connect(login, grid = Grid.AGNI)
            val _ = host.observedConnectedForTesting.awaitState(timeoutMs = 5_000L, what = "ViewerHost observed CONNECTED") { it }
            val _ = host.session.capabilitiesSettled.awaitState(timeoutMs = 5_000L, what = "capabilities settled") { it }

            // Reconnect must NOT push the stale saved hover height to AgentPreferences or AgentSetAppearance.
            assertFalse("Reconnect must not arm a pending hover height override", host.session.hasPendingHoverHeightOverride)
            assertTrue(
                "Reconnect must not POST stale saved hover_height to AgentPreferences",
                agentPreferencesHoverPosts.isEmpty(),
            )
            assertEquals(
                "Reconnect must not send fallback AgentSetAppearance for saved hover height",
                0,
                agentSetAppearanceCount.get(),
            )
            assertEquals(
                "localHoverHeight must start at server appearance default (0f) rather than stale Prefs",
                0f,
                host.localHoverHeight.value,
                1e-4f,
            )

            // Authoritative server AvatarAppearance updates both localHoverHeight and Prefs.
            sim.injectAvatarAppearance(cofVersion = 1, hoverZ = -0.35f)
            val _ = host.localHoverHeight.awaitState(timeoutMs = 5_000L, what = "server hover -0.35m") {
                abs(it - (-0.35f)) < 1e-4f
            }
            assertEquals(-0.35f, host.localHoverHeight.value, 1e-4f)
            assertEquals(
                "Authoritative server hover update must refresh Prefs",
                -0.35f,
                prefs.avatarHoverHeight(agentId),
                1e-4f,
            )

            // Near-zero authoritative server hover snaps to 0f in both localHoverHeight and Prefs.
            sim.injectAvatarAppearance(cofVersion = 2, hoverZ = 0.002f)
            val _ = host.localHoverHeight.awaitState(timeoutMs = 5_000L, what = "server hover snapped to 0f") {
                it == 0f
            }
            assertEquals(0f, host.localHoverHeight.value, 1e-4f)
            assertEquals(
                "Near-zero authoritative server hover update must snap Prefs to 0f",
                0f,
                prefs.avatarHoverHeight(agentId),
                1e-4f,
            )

            // Explicit user edits still apply locally, persist to Prefs, and sync to AgentPreferences.
            host.setLocalHoverHeight(0.45f, syncImmediately = true)
            activitySignal.awaitCondition(timeoutMs = 5_000L, what = "explicit hover_height POST") {
                agentPreferencesHoverPosts.any { abs(it - 0.45) < 1e-4 }
            }
            assertEquals(0.45f, host.localHoverHeight.value, 1e-4f)
            assertEquals(0.45f, prefs.avatarHoverHeight(agentId), 1e-4f)
        } finally {
            host.session.logout()
            sim.close()
        }
    }

    @Test
    fun snackbarUndoAfterRevertAndResetNeutralSyncsUndoStackAndHandlesMidDrag() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555591")
        val shapeItemId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 100.toByte()
        }
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Studio Shape")
            .withSliderNormalized(heightSpec, 100f / 255f)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarId, AvatarAppearanceState(avatarId = avatarId, visualParams = serverParams, revision = 1L))
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)

        // Edit A (committed) -> Edit B (in-progress drag, dragStartSnapshot != null).
        val afterEditA = controller.onSliderCommitted(heightSpec, 0.60f, shapeItemId)
        val heightA = afterEditA.params[VisualParams.IDX_HEIGHT]
        val afterDragB = controller.onSliderChanged(heightSpec, 0.85f, shapeItemId)
        val heightB = afterDragB.params[VisualParams.IDX_HEIGHT]
        assertTrue(afterDragB.dragStartSnapshot != null)

        // Capture settled pre-revert history and revert.
        val settledPreRevert = afterDragB.onSliderDragFinished()
        val preRevertWearable = afterDragB.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preRevertParams = afterDragB.params.copyOf()
        val afterRevert = controller.onRevert()
        assertEquals(100.toByte(), afterRevert.params[VisualParams.IDX_HEIGHT])
        val revertRevision = afterRevert.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        assertTrue(revertRevision > afterDragB.slotRevisionFor(WearableType.SHAPE, shapeItemId))

        // Snackbar Undo restores B without leaving a duplicate B on top of undoStack.
        val restoredAfterRevert = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRevision,
            previousUndoStack = settledPreRevert.undoStack,
            previousRedoStack = settledPreRevert.redoStack,
        )
        assertEquals(heightB, restoredAfterRevert.params[VisualParams.IDX_HEIGHT])
        assertEquals(null, restoredAfterRevert.dragStartSnapshot)
        assertEquals(settledPreRevert.undoStack, restoredAfterRevert.undoStack)
        assertEquals(settledPreRevert.redoStack, restoredAfterRevert.redoStack)

        // Follow-up toolbar Undo must immediately step back from B -> A -> baseline (no silent no-op).
        val undoToA = controller.onUndo()
        assertEquals("First onUndo after snackbar Undo must step back to Edit A", heightA, undoToA.params[VisualParams.IDX_HEIGHT])
        val undoToBase = controller.onUndo()
        assertEquals("Second onUndo must step back to baseline", 100.toByte(), undoToBase.params[VisualParams.IDX_HEIGHT])

        // Redo back to B, then test Reset Neutral + snackbar Undo with explicit history.
        val _ = controller.onRedo()
        val backAtB = controller.onRedo()
        assertEquals(heightB, backAtB.params[VisualParams.IDX_HEIGHT])
        val preResetWearable = backAtB.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preResetParams = backAtB.params.copyOf()
        val preResetUndo = backAtB.undoStack
        val preResetRedo = backAtB.redoStack
        val afterReset = controller.onResetNeutral(shapeItemId)
        val resetRevision = afterReset.slotRevisionFor(WearableType.SHAPE, shapeItemId)

        val restoredAfterReset = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preResetWearable,
            previousParams = preResetParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = resetRevision,
            previousUndoStack = preResetUndo,
            previousRedoStack = preResetRedo,
        )
        assertEquals(heightB, restoredAfterReset.params[VisualParams.IDX_HEIGHT])
        assertEquals(preResetUndo, restoredAfterReset.undoStack)
        val undoAfterResetRestore = controller.onUndo()
        assertEquals(heightA, undoAfterResetRestore.params[VisualParams.IDX_HEIGHT])

        // Legacy callers omitting previousUndoStack also drop a duplicate top undoStack entry.
        val _ = controller.onRedo()
        val atBAgain = controller.state.value
        val _ = controller.onResetNeutral(shapeItemId)
        val restoredLegacy = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = atBAgain.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = atBAgain.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
        )
        assertEquals(heightB, restoredLegacy.params[VisualParams.IDX_HEIGHT])
        assertEquals(atBAgain.undoStack.size, restoredLegacy.undoStack.size)
        assertEquals(heightA, controller.onUndo().params[VisualParams.IDX_HEIGHT])

        // Defensive onUndo deduplication: if a duplicate current snapshot is ever on top of undoStack, skip it.
        val dupTop = controller.state.value
        val currentSnapshot = dupTop.onRevert().undoStack.last()
        val withDup = dupTop.copy(undoStack = dupTop.undoStack + currentSnapshot)
        val skippedDup = withDup.onUndo()
        assertEquals(100.toByte(), skippedDup.params[VisualParams.IDX_HEIGHT])
    }

    @Test
    fun snackbarUndoRejectsStaleTapsAfterEditSyncResetAndDoubleTapWhileAllowingOtherSlots() {
        val avatarA = UUID.fromString("11111111-2222-3333-4444-555555555592")
        val avatarB = UUID.fromString("11111111-2222-3333-4444-555555555593")
        val shapeItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111101")
        val skinItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111102")
        val hairItemId = UUID.fromString("dddddddd-2222-4111-8111-111111111103")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val hairSpec = VisualParams.slidersFor(WearableType.HAIR).first { it.paramIndex >= 0 }

        val serverParams = VisualParams.defaultParams().also {
            it[VisualParams.IDX_HEIGHT] = 120.toByte()
            it[skinSpec.paramIndex] = 60.toByte()
            it[hairSpec.paramIndex] = 80.toByte()
        }
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Shape").withSliderNormalized(heightSpec, 120f / 255f)
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Skin").withSliderNormalized(skinSpec, 60f / 255f)
        val baseHair = LLWearable.createDefault(WearableType.HAIR, "Hair").withSliderNormalized(hairSpec, 80f / 255f)

        val controller = AppearanceDraftController(setSessionEditingDirty = {})
        controller.bindSelfId(avatarA, AvatarAppearanceState(avatarId = avatarA, visualParams = serverParams, revision = 1L))
        controller.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        controller.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
        controller.onWearableLoaded(WearableType.HAIR, baseHair, hairItemId)

        // 1. Concurrent SKIN edit, HAIR save, and onSyncStarted must NOT invalidate SHAPE snackbar undo.
        val editedShape = controller.onSliderCommitted(heightSpec, 0.85f, shapeItemId)
        val preRevertWearable = editedShape.activeWearableFor(WearableType.SHAPE, shapeItemId)
        val preRevertParams = editedShape.params.copyOf()
        val preRevertUndo = editedShape.undoStack
        val afterRevert = controller.onRevert()
        val revertRev = afterRevert.slotRevisionFor(WearableType.SHAPE, shapeItemId)

        val _ = controller.onSliderCommitted(skinSpec, 0.90f, skinItemId)
        val editedHair = baseHair.withSliderNormalized(hairSpec, 0.25f)
        val _ = controller.onWearableEdited(WearableType.HAIR, editedHair, VisualParams.writeSlider(controller.state.value.params, hairSpec, 0.25f), hairItemId)
        controller.onWearableSaved(WearableType.HAIR, editedHair, hairItemId)
        controller.onSyncStarted()

        assertEquals(revertRev, controller.state.value.slotRevisionFor(WearableType.SHAPE, shapeItemId))
        val restored = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRev,
            previousUndoStack = preRevertUndo,
            previousRedoStack = emptyList(),
        )
        assertEquals(editedShape.params[VisualParams.IDX_HEIGHT], restored.params[VisualParams.IDX_HEIGHT])
        assertTrue(restored.isSlotDirty(WearableType.SKIN, skinItemId))
        assertTrue(restored.syncPending)

        // 2. Double-tapping the same snackbar Undo is ignored because restoreSlotSnapshot bumped revision.
        val doubleTap = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revertRev,
            previousUndoStack = preRevertUndo,
            previousRedoStack = emptyList(),
        )
        assertTrue("Second tap on same snackbar must be a no-op", doubleTap === restored)

        // 3. Stale snackbar after a newer SHAPE edit must be ignored.
        val preReset = controller.state.value
        val afterReset = controller.onResetNeutral(shapeItemId)
        val resetRev = afterReset.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        val newerEdit = controller.onSliderCommitted(heightSpec, 0.30f, shapeItemId)
        val staleAfterEdit = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preReset.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = preReset.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = resetRev,
            previousUndoStack = preReset.undoStack,
            previousRedoStack = preReset.redoStack,
        )
        assertTrue("Stale snackbar after newer shape edit must be ignored", staleAfterEdit === newerEdit)
        assertEquals(newerEdit.params[VisualParams.IDX_HEIGHT], staleAfterEdit.params[VisualParams.IDX_HEIGHT])

        // 4. Stale snackbar after grid sync (onSyncedToGrid) must be ignored.
        val afterRevert2 = controller.onRevert()
        val revert2Rev = afterRevert2.slotRevisionFor(WearableType.SHAPE, shapeItemId)
        controller.onSyncStarted()
        controller.onSyncStateChanged(AppearanceSyncState.Succeeded(), shapeItemId = shapeItemId)
        val afterSync = controller.state.value
        val staleAfterSync = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = newerEdit.activeWearableFor(WearableType.SHAPE, shapeItemId),
            previousParams = newerEdit.params.copyOf(),
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revert2Rev,
        )
        assertTrue("Stale snackbar after grid sync must be ignored", staleAfterSync === afterSync)

        // 5. Stale snackbar after avatar switch (bindSelfId) or reset() must be ignored (slotRevisions resets to 0L).
        controller.bindSelfId(avatarB, AvatarAppearanceState(avatarId = avatarB, visualParams = serverParams, revision = 1L))
        val afterAvatarSwitch = controller.state.value
        assertEquals(0L, afterAvatarSwitch.slotRevisionFor(WearableType.SHAPE, shapeItemId))
        val staleAfterSwitch = controller.restoreSlotSnapshot(
            slot = WearableType.SHAPE,
            previousWearable = preRevertWearable,
            previousParams = preRevertParams,
            wasSlotDirty = true,
            itemId = shapeItemId,
            expectedSlotRevision = revert2Rev,
        )
        assertTrue("Stale snackbar after avatar switch must be ignored", staleAfterSwitch === afterAvatarSwitch)
    }
}
