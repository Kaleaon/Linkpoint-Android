package app.linkpoint.viewer

import android.content.Intent
import android.content.pm.ShortcutManager
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.locale.AppLocaleController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class LauncherShortcutTrampolineRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun mainActivityIgnoresExternalLauncherShortcutIntents() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()
        host.prefs.startLocation = "last"
        val landmarkId = UUID.randomUUID()

        val spoofedIntents = listOf(
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_TELEPORT_HOME
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_UPLOAD_TEXTURE
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
                putExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID, landmarkId.toString())
                putExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME, "Spoofed Landmark")
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT
                putExtra(LauncherShortcutActions.EXTRA_GRID_KEY, "agni")
                putExtra(LauncherShortcutActions.EXTRA_RESIDENT_NAME, "Alice Resident")
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_EQUIP_OUTFIT
                putExtra(LauncherShortcutActions.EXTRA_OUTFIT_FOLDER_ID, UUID.randomUUID().toString())
                putExtra(LauncherShortcutActions.EXTRA_OUTFIT_NAME, "Spoofed Outfit")
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID, UUID.randomUUID().toString())
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME, "Spoofed Friend")
            },
            Intent(app, MainActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_PROFILE
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID, UUID.randomUUID().toString())
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME, "Spoofed Friend")
            },
        )

        for (spoofed in spoofedIntents) {
            val controller = Robolectric.buildActivity(MainActivity::class.java, spoofed).setup()
            try {
                assertNull(
                    "MainActivity must ignore ${spoofed.action} for pendingShortcutAction",
                    host.pendingShortcutAction.value,
                )
                assertNull(
                    "MainActivity must ignore ${spoofed.action} for pendingInboundUpload",
                    host.pendingInboundUpload.value,
                )
                assertEquals(
                    "MainActivity must not mutate startLocation from ${spoofed.action}",
                    "last",
                    host.prefs.startLocation,
                )
            } finally {
                val _ = controller.pause().stop().destroy()
            }
        }
    }

    @Test
    fun trampolineDispatchesTeleportHomeAndOpensMainActivity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()
        host.prefs.startLocation = "last"

        val intent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_TELEPORT_HOME
        }
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, intent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            assertEquals("home", host.prefs.startLocation)
            assertEquals(PendingShortcutAction.TeleportHome, host.pendingShortcutAction.value)
            val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Trampoline must launch MainActivity", nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
            assertNull("MainActivity launch intent must not forward shortcut action", nextIntent.action)
        } finally {
            host.dismissPendingInboundActions()
            val _ = controller.destroy()
        }
    }

    @Test
    fun trampolineDispatchesUploadTextureAndLandmarkShortcuts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()

        val uploadIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_UPLOAD_TEXTURE
        }
        val uploadController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, uploadIntent)
        val uploadActivity = uploadController.create().get()
        try {
            assertTrue(uploadActivity.isFinishing)
            assertEquals(PendingInboundUpload.OpenTextureMode, host.pendingInboundUpload.value)
            val nextIntent = Shadows.shadowOf(uploadActivity).nextStartedActivity
            assertNotNull(nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
        } finally {
            host.dismissPendingInboundActions()
            val _ = uploadController.destroy()
        }

        val landmarkAssetId = UUID.randomUUID()
        val landmarkIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
            putExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID, landmarkAssetId.toString())
            putExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME, "Home Sandbox")
        }
        val landmarkController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, landmarkIntent)
        val landmarkActivity = landmarkController.create().get()
        try {
            assertTrue(landmarkActivity.isFinishing)
            assertEquals(
                PendingShortcutAction.TeleportLandmark(
                    assetId = landmarkAssetId,
                    landmarkName = "Home Sandbox",
                ),
                host.pendingShortcutAction.value,
            )
            val nextIntent = Shadows.shadowOf(landmarkActivity).nextStartedActivity
            assertNotNull(nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
        } finally {
            host.dismissPendingInboundActions()
            val _ = landmarkController.destroy()
        }
    }

    @Test
    fun trampolineRejectsMalformedShortcutWithoutLaunchingMainActivity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()

        val malformedIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
            putExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID, "not-a-uuid")
        }
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, malformedIntent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            assertNull(Shadows.shadowOf(activity).nextStartedActivity)
            assertNull(host.pendingShortcutAction.value)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun dynamicShortcutPublisherTargetsNonExportedLauncherShortcutActivity() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val landmarkAssetId = UUID.randomUUID()
        val accounts = listOf(
            SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Alice Resident",
                lastLoginMs = 1_700_000_000_000L,
            ),
        )
        val landmarks = listOf(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Favorite Plaza",
                assetId = landmarkAssetId,
                assetType = 3,
                invType = 3,
                description = "",
            ),
        )

        LauncherShortcutPublisher.publish(app, accounts, landmarks)
        val dynamicShortcuts = ShortcutManagerCompat.getDynamicShortcuts(app)
        val managed = dynamicShortcuts.filter { it.id in LauncherShortcutPublisher.MANAGED_DYNAMIC_SHORTCUT_IDS }
        assertEquals(2, managed.size)
        for (shortcut in managed) {
            assertEquals(
                "Dynamic shortcut ${shortcut.id} must target non-exported LauncherShortcutActivity",
                LauncherShortcutActivity::class.java.name,
                shortcut.intent.component?.className,
            )
        }
    }

    @Test
    fun trampolineDispatchesOutfitFriendImAndFriendProfileDeepLinks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()

        val outfitFolderId = UUID.randomUUID()
        val outfitIntent = LauncherShortcutPlanner.buildEquipOutfitIntent(
            context = app,
            folderId = outfitFolderId,
            outfitName = "Cyberpunk Jacket",
        )
        val outfitController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, outfitIntent)
        val outfitActivity = outfitController.create().get()
        try {
            assertTrue(outfitActivity.isFinishing)
            assertEquals(
                PendingShortcutAction.EquipOutfit(
                    folderId = outfitFolderId,
                    outfitName = "Cyberpunk Jacket",
                ),
                host.pendingShortcutAction.value,
            )
            assertEquals(
                MainActivity::class.java.name,
                Shadows.shadowOf(outfitActivity).nextStartedActivity?.component?.className,
            )
        } finally {
            host.dismissPendingInboundActions()
            val _ = outfitController.destroy()
        }

        val friendId = UUID.randomUUID()
        val friendImIntent = LauncherShortcutPlanner.buildOpenFriendImIntent(
            context = app,
            agentId = friendId,
            friendName = "Maya Resident",
        )
        val imController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, friendImIntent)
        val imActivity = imController.create().get()
        try {
            assertTrue(imActivity.isFinishing)
            assertEquals(
                PendingShortcutAction.OpenFriendIm(
                    agentId = friendId,
                    friendName = "Maya Resident",
                ),
                host.pendingShortcutAction.value,
            )
            assertEquals(
                MainActivity::class.java.name,
                Shadows.shadowOf(imActivity).nextStartedActivity?.component?.className,
            )
        } finally {
            host.dismissPendingInboundActions()
            val _ = imController.destroy()
        }

        val friendProfileIntent = LauncherShortcutPlanner.buildOpenFriendProfileIntent(
            context = app,
            agentId = friendId,
            friendName = "Maya Resident",
        )
        val profileController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, friendProfileIntent)
        val profileActivity = profileController.create().get()
        try {
            assertTrue(profileActivity.isFinishing)
            assertEquals(
                PendingShortcutAction.OpenFriendProfile(
                    agentId = friendId,
                    friendName = "Maya Resident",
                ),
                host.pendingShortcutAction.value,
            )
            assertEquals(
                MainActivity::class.java.name,
                Shadows.shadowOf(profileActivity).nextStartedActivity?.component?.className,
            )
        } finally {
            host.dismissPendingInboundActions()
            val _ = profileController.destroy()
        }
    }

    @Test
    fun coldStartTrampolineInitializesHostAndOpensMainActivityForValidShortcut() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must be uninitialized on cold start", app.hostOrNull)

        val intent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_TELEPORT_HOME
        }
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, intent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            val initializedHost = app.hostOrNull
            assertNotNull("Valid cold-start shortcut must initialize ViewerHost", initializedHost)
            assertEquals("home", initializedHost!!.prefs.startLocation)
            assertEquals(PendingShortcutAction.TeleportHome, initializedHost.pendingShortcutAction.value)
            val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Trampoline must launch MainActivity on cold start", nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
            assertNull("MainActivity launch intent must not forward shortcut action", nextIntent.action)
        } finally {
            app.hostOrNull?.dismissPendingInboundActions()
            val _ = controller.destroy()
        }
    }

    @Test
    fun coldStartTrampolineInitializesHostForAppSearchDeepLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must be uninitialized on cold start", app.hostOrNull)

        val outfitFolderId = UUID.randomUUID()
        val outfitIntent = LauncherShortcutPlanner.buildEquipOutfitIntent(
            context = app,
            folderId = outfitFolderId,
            outfitName = "Cold Start Outfit",
        )
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, outfitIntent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            val initializedHost = app.hostOrNull
            assertNotNull("Valid cold-start AppSearch intent must initialize ViewerHost", initializedHost)
            assertEquals(
                PendingShortcutAction.EquipOutfit(
                    folderId = outfitFolderId,
                    outfitName = "Cold Start Outfit",
                ),
                initializedHost!!.pendingShortcutAction.value,
            )
            val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Trampoline must launch MainActivity on cold start", nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
            assertNull("MainActivity launch intent must not forward shortcut action", nextIntent.action)
        } finally {
            app.hostOrNull?.dismissPendingInboundActions()
            val _ = controller.destroy()
        }
    }

    @Test
    fun coldStartTrampolineRejectsMalformedShortcutWithoutInitializingHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must be uninitialized on cold start", app.hostOrNull)

        val malformedIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
            putExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID, "not-a-uuid")
        }
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, malformedIntent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            assertNull("Malformed cold-start shortcut must not launch MainActivity", Shadows.shadowOf(activity).nextStartedActivity)
            assertNull("Malformed cold-start shortcut must not initialize ViewerHost", app.hostOrNull)
        } finally {
            val _ = controller.destroy()
        }
    }

    @Test
    fun trampolineOnNewIntentWorksOnColdAndWarmProcesses() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must be uninitialized on cold start", app.hostOrNull)

        val emptyIntent = Intent(app, LauncherShortcutActivity::class.java)
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, emptyIntent)
        val activity = controller.create().get()
        try {
            assertTrue(activity.isFinishing)
            assertNull("Empty initial intent must leave ViewerHost uninitialized", app.hostOrNull)
            assertNull(Shadows.shadowOf(activity).nextStartedActivity)

            val firstIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_TELEPORT_HOME
            }
            val _ = controller.newIntent(firstIntent)
            val initializedHost = app.hostOrNull
            assertNotNull("Valid onNewIntent on cold process must initialize ViewerHost", initializedHost)
            assertEquals(PendingShortcutAction.TeleportHome, initializedHost!!.pendingShortcutAction.value)
            val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Valid onNewIntent must launch MainActivity", nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
            assertNull(nextIntent.action)

            val secondIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_UPLOAD_TEXTURE
            }
            val _ = controller.newIntent(secondIntent)
            assertEquals(
                "Valid onNewIntent on warm process must dispatch second shortcut action",
                PendingInboundUpload.OpenTextureMode,
                initializedHost.pendingInboundUpload.value,
            )
        } finally {
            app.hostOrNull?.dismissPendingInboundActions()
            val _ = controller.destroy()
        }
    }

    @Test
    fun systemSearchIndexingPrivacyTogglePersistsState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setSystemSearchIndexingEnabled(false)
        assertEquals(false, host.systemSearchIndexingEnabled.value)
        assertEquals(false, host.prefs.systemSearchIndexingEnabled)
        host.setSystemSearchIndexingEnabled(true)
        assertEquals(true, host.systemSearchIndexingEnabled.value)
        assertEquals(true, host.prefs.systemSearchIndexingEnabled)
    }

    @Test
    fun requestPinRoutineShortcutLocalizesBuiltInRoutineAndRefreshUpdatesPinnedShortcuts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        // Pin a built-in routine in French and verify localized shortLabel and longLabel at pin time.
        val frContext = AppLocaleController.createTargetLocaleContext(app, "fr")
        val builtIn = BuiltInRoutines.PHOTO_STUDIO
        assertTrue(LauncherShortcutPublisher.requestPinRoutineShortcut(frContext, builtIn))

        val customRoutine = BuiltInRoutines.PHOTO_STUDIO.copy(
            id = "custom_club_night",
            name = "Club Night",
            summary = "Custom routine",
            steps = emptyList(),
            isBuiltIn = false,
        )
        assertTrue(LauncherShortcutPublisher.requestPinRoutineShortcut(app, customRoutine))

        // Add an unmanaged conversation shortcut to verify it remains untouched.
        val unmanagedId = "conversation_unmanaged_test"
        val unmanagedShortcut = ShortcutInfoCompat.Builder(app, unmanagedId)
            .setShortLabel("Maya")
            .setLongLabel("Chat with Maya")
            .setIcon(IconCompat.createWithResource(app, R.drawable.ic_shortcut_account))
            .setIntent(Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
            .build()
        val _ = ShortcutManagerCompat.addDynamicShortcuts(app, listOf(unmanagedShortcut))

        val pinnedBefore = ShortcutManagerCompat.getShortcuts(app, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .associateBy { it.id }
        val builtInId = LauncherShortcutPlanner.pinnedRoutineShortcutId(builtIn.id)
        val customId = LauncherShortcutPlanner.pinnedRoutineShortcutId(customRoutine.id)

        val frBuiltInName = frContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        val enBuiltInName = app.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        assertNotEquals(enBuiltInName, frBuiltInName)
        assertEquals(frBuiltInName, pinnedBefore[builtInId]?.shortLabel?.toString())
        assertEquals(
            frContext.getString(ViewerHostR.string.shortcut_run_routine_long, frBuiltInName),
            pinnedBefore[builtInId]?.longLabel?.toString(),
        )
        assertEquals(
            LauncherShortcutActivity::class.java.name,
            pinnedBefore[builtInId]?.intent?.component?.className,
        )

        // Switch to Japanese and refresh localized labels without initializing ViewerHost.
        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        LauncherShortcutPublisher.refreshLocalizedLabels(jaContext)

        // Read via ShortcutManager.pinnedShortcuts because Robolectric's ShadowShortcutManager.updateShortcuts
        // updates activePinnedShortcuts without re-applying FLAG_PINNED for getShortcuts(FLAG_MATCH_PINNED).
        val shortcutManager = app.getSystemService(ShortcutManager::class.java)!!
        val pinnedAfter = shortcutManager.pinnedShortcuts.associateBy { it.id }
        val jaBuiltInName = jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        assertNotEquals(frBuiltInName, jaBuiltInName)
        assertEquals(jaBuiltInName, pinnedAfter[builtInId]?.shortLabel?.toString())
        assertEquals(
            jaContext.getString(ViewerHostR.string.shortcut_run_routine_long, jaBuiltInName),
            pinnedAfter[builtInId]?.longLabel?.toString(),
        )
        assertEquals("Club Night", pinnedAfter[customId]?.shortLabel?.toString())
        assertEquals(
            jaContext.getString(ViewerHostR.string.shortcut_run_routine_long, "Club Night"),
            pinnedAfter[customId]?.longLabel?.toString(),
        )

        // Unmanaged conversation shortcut remains untouched.
        val dynamicAfter = ShortcutManagerCompat.getDynamicShortcuts(app).associateBy { it.id }
        assertEquals("Maya", dynamicAfter[unmanagedId]?.shortLabel?.toString())
        assertEquals("Chat with Maya", dynamicAfter[unmanagedId]?.longLabel?.toString())
        assertNull("refreshLocalizedLabels must not initialize ViewerHost", app.hostOrNull)
    }

    @Test
    fun refreshLocalizedLabelsUpdatesDynamicShortcutsFromPrefsWithoutInitializingHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertNull("Precondition: ViewerHost must start uninitialized", app.hostOrNull)

        val account = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            lastLoginMs = 1_700_000_000_000L,
        )
        val _ = Prefs(app).upsertSavedAccount(account)
        val landmark = InventoryItem(
            id = UUID.randomUUID(),
            parentId = UUID.randomUUID(),
            name = "Ahern Plaza",
            assetId = UUID.randomUUID(),
            assetType = 3,
            invType = 3,
            description = "",
        )
        LauncherShortcutPublisher.publish(app, listOf(account), listOf(landmark))

        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        LauncherShortcutPublisher.refreshLocalizedLabels(jaContext)

        val dynamicAfter = ShortcutManagerCompat.getDynamicShortcuts(app).associateBy { it.id }
        assertEquals(
            jaContext.getString(ViewerHostR.string.shortcut_switch_account_long, "Alice Resident", "Second Life"),
            dynamicAfter[LauncherShortcutActions.ID_DYNAMIC_SAVED_ACCOUNT]?.longLabel?.toString(),
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.shortcut_teleport_landmark_long, "Ahern Plaza"),
            dynamicAfter[LauncherShortcutActions.ID_DYNAMIC_FAVORITE_LANDMARK]?.longLabel?.toString(),
        )
        assertNull("refreshLocalizedLabels must not initialize ViewerHost", app.hostOrNull)
    }

    @Test
    fun trampolineResolvesShortcutFallbackLabelsInPerAppLocaleOnApi31() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(app)
        prefs.appLanguageTag = "ja"
        AppLocaleController.sdkIntOverrideForTest = Build.VERSION_CODES.S
        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        val host = app.host
        host.dismissPendingInboundActions()

        try {
            val landmarkAssetId = UUID.randomUUID()
            val landmarkIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_TELEPORT_LANDMARK
                putExtra(LauncherShortcutActions.EXTRA_LANDMARK_ASSET_ID, landmarkAssetId.toString())
                putExtra(LauncherShortcutActions.EXTRA_LANDMARK_NAME, "   ")
            }
            val landmarkController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, landmarkIntent)
            try {
                val _ = landmarkController.create().get()
                val expectedLabel = jaContext.getString(ViewerHostR.string.shortcut_fallback_favorite_landmark)
                val enLabel = app.getString(ViewerHostR.string.shortcut_fallback_favorite_landmark)
                assertNotEquals(enLabel, expectedLabel)
                assertEquals(
                    PendingShortcutAction.TeleportLandmark(
                        assetId = landmarkAssetId,
                        landmarkName = expectedLabel,
                    ),
                    host.pendingShortcutAction.value,
                )
            } finally {
                host.dismissPendingInboundActions()
                val _ = landmarkController.destroy()
            }

            val outfitFolderId = UUID.randomUUID()
            val outfitIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_EQUIP_OUTFIT
                putExtra(LauncherShortcutActions.EXTRA_OUTFIT_FOLDER_ID, outfitFolderId.toString())
                putExtra(LauncherShortcutActions.EXTRA_OUTFIT_NAME, "")
            }
            val outfitController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, outfitIntent)
            try {
                val _ = outfitController.create().get()
                val expectedOutfit = jaContext.getString(ViewerHostR.string.offline_hub_inventory_type_outfit)
                assertEquals(
                    PendingShortcutAction.EquipOutfit(
                        folderId = outfitFolderId,
                        outfitName = expectedOutfit,
                    ),
                    host.pendingShortcutAction.value,
                )
            } finally {
                host.dismissPendingInboundActions()
                val _ = outfitController.destroy()
            }

            val friendId = UUID.randomUUID()
            val friendIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
                action = LauncherShortcutActions.ACTION_OPEN_FRIEND_IM
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_AGENT_ID, friendId.toString())
                putExtra(LauncherShortcutActions.EXTRA_FRIEND_NAME, "")
            }
            val friendController = Robolectric.buildActivity(LauncherShortcutActivity::class.java, friendIntent)
            try {
                val _ = friendController.create().get()
                val expectedResident = jaContext.getString(ViewerHostR.string.notif_fallback_resident)
                assertEquals(
                    PendingShortcutAction.OpenFriendIm(
                        agentId = friendId,
                        friendName = expectedResident,
                    ),
                    host.pendingShortcutAction.value,
                )
            } finally {
                host.dismissPendingInboundActions()
                val _ = friendController.destroy()
            }
        } finally {
            AppLocaleController.sdkIntOverrideForTest = null
            prefs.appLanguageTag = ""
        }
    }

    @Test
    fun trampolineSwitchAccountQueuesBiometricGateWhenBiometricUnlockEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.dismissPendingInboundActions()
        val prevBiometric = host.biometricSavedAccountUnlockEnabled.value
        val profile = SavedAccountProfile(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Biometric Alt",
            startLocation = "last",
            lastLoginMs = 1_700_000_000_000L,
        )
        host.prefs.upsertSavedAccount(profile)
        val previousSavedAccounts = host.savedAccounts.value
        host.savedAccounts.value = listOf(profile) + previousSavedAccounts.filterNot {
            it.gridKey.equals(profile.gridKey, ignoreCase = true) &&
                it.residentName.equals(profile.residentName, ignoreCase = true)
        }
        val savedPwdKey = AccountKey.passwordStorageKey(profile.gridKey, profile.residentName)
        val sp = app.getSharedPreferences(Prefs.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val hadSavedPwdEntry = sp.contains(savedPwdKey)
        sp.edit().putString(savedPwdKey, "encrypted-placeholder").apply()
        assertTrue(host.prefs.hasSavedPassword(profile.gridKey, profile.residentName))
        host.setBiometricSavedAccountUnlockEnabled(true)

        val switchIntent = Intent(app, LauncherShortcutActivity::class.java).apply {
            action = LauncherShortcutActions.ACTION_SWITCH_ACCOUNT
            putExtra(LauncherShortcutActions.EXTRA_GRID_KEY, profile.gridKey)
            putExtra(LauncherShortcutActions.EXTRA_RESIDENT_NAME, profile.residentName)
        }
        val controller = Robolectric.buildActivity(LauncherShortcutActivity::class.java, switchIntent)
        try {
            val activity = controller.create().get()
            assertTrue(activity.isFinishing)
            assertEquals(
                "SwitchAccount shortcut must route through pendingBiometricAccountSwitch when biometric unlock is enabled",
                profile,
                host.pendingBiometricAccountSwitch.value,
            )
            val nextIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Trampoline must launch MainActivity for foreground biometric prompt", nextIntent)
            assertEquals(MainActivity::class.java.name, nextIntent.component?.className)
            assertEquals(LoginUi.Idle, host.loginUi.value)
        } finally {
            host.dismissPendingInboundActions()
            host.setBiometricSavedAccountUnlockEnabled(prevBiometric)
            if (!hadSavedPwdEntry) {
                sp.edit().remove(savedPwdKey).apply()
            }
            val _ = controller.destroy()
        }
    }
}
