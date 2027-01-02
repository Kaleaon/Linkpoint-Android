package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.core.tools.SUPPORTED_RESTRICTION_BEHAVIOURS
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.rlvaOwnerVerificationMode
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RlvaSafetyHubComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun activeLocksTabReleasesSingleObjectWithoutClearingOtherObjects() {
        val host = createHost("rlva_hub_release_single_prefs")
        host.setRlvaEnabled(true)

        val chairId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val collarId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(chairId, "Velvet Lounge Chair", "@unsit=n,fly=n")
        val _ = host.session.rlva.processCommand(collarId, "Obsidian Collar v4", "@tplure=n")
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        // Verify 48dp touch targets on tabs, release button, and emergency footer.
        val _ = composeRule.onNodeWithTag("rlva_hub_tab_locks").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("rlva_hub_tab_policies").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("rlva_hub_tab_log").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("rlva_release_object_$chairId").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("rlva_disable_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Plain-language label alongside raw @behaviour code.
        val _ = composeRule.onNodeWithText("Prevent Standing", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@unsit=n)", substring = true).assertIsDisplayed()

        // Release only the chair; collar must remain active.
        val _ = composeRule.onNodeWithTag("rlva_release_object_$chairId").performClick()
        composeRule.waitForIdle()

        assertEquals(1, host.session.rlvaRestrictions.value.size)
        assertEquals(collarId, host.session.rlvaRestrictions.value.single().objectId)
        assertTrue(host.session.rlva.canUnsit())
        assertFalse(host.session.rlva.canAcceptTeleportLure())
    }

    @Test
    fun trustPoliciesTabAppliesPresetAndCategoryTogglesWithPinnedEmergencyFooter() {
        val host = createHost("rlva_hub_policies_prefs")
        host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    initialTab = RlvaHubTab.TRUST_POLICIES,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        // Emergency footer remains reachable on the Trust Policies tab.
        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_disable_button").assertIsDisplayed()

        // Selecting Furniture Safe updates host & session trust policy.
        val _ = composeRule.onNodeWithTag("rlva_preset_furniture_safe")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(RlvaTrustPreset.FURNITURE_SAFE, host.rlvaTrustPolicy.value.preset)
        assertTrue(host.rlvaTrustPolicy.value.isCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT))
        assertFalse(host.rlvaTrustPolicy.value.isCategoryAllowed(RlvaCommandCategory.OUTFIT_AND_INVENTORY))
        assertTrue(host.rlvaTrustPolicy.value.allowNonOwnerSafeCategories)
    }

    @Test
    fun togglingCategoryAfterFurnitureSafeTransitionsToFailClosedCustomAndKeepsEmergencyFooter() {
        val host = createHost("rlva_hub_furniture_to_custom_prefs")
        host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    initialTab = RlvaHubTab.TRUST_POLICIES,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rlva_preset_furniture_safe")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(RlvaTrustPreset.FURNITURE_SAFE, host.rlvaTrustPolicy.value.preset)
        assertTrue(host.rlvaTrustPolicy.value.allowNonOwnerSafeCategories)

        val _ = composeRule.onNodeWithTag("rlva_category_toggle_outfit_and_inventory")
            .performClick()
        composeRule.waitForIdle()

        assertEquals(RlvaTrustPreset.CUSTOM, host.rlvaTrustPolicy.value.preset)
        assertFalse(host.rlvaTrustPolicy.value.allowNonOwnerSafeCategories)
        assertTrue(host.rlvaTrustPolicy.value.isCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT))
        assertTrue(host.rlvaTrustPolicy.value.isCategoryAllowed(RlvaCommandCategory.OUTFIT_AND_INVENTORY))
        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_disable_button").assertIsDisplayed()
    }

    @Test
    fun commandLogTabShowsRejectedOwnerWithTrustOwnerAndClearLogActions() {
        val host = createHost("rlva_hub_command_log_prefs")
        host.setRlvaEnabled(true)

        val relayId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val friendOwnerId = UUID.fromString("30000000-0000-4000-8000-000000000099")
        host.session.recordRlvaRejectedOwnerCommand(
            objectId = relayId,
            objectName = "Club Relay",
            ownerId = friendOwnerId,
            rawMessage = "@tpto:100/200/30=force",
            timestampMs = 5_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    initialTab = RlvaHubTab.COMMAND_LOG,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Rejected owner", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_trust_owner_$friendOwnerId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue(friendOwnerId in host.rlvaTrustedOwners.value)
        assertEquals(RlvaOwnerVerificationMode.TRUSTED_OWNERS, host.rlvaOwnerVerificationMode.value)

        val _ = composeRule.onNodeWithTag("rlva_clear_log_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Dismissing the dialog leaves the audit log intact
        val _ = composeRule.onNodeWithTag("rlva_clear_log_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertFalse(host.session.rlvaAuditLog.value.isEmpty())

        // Confirming clears the audit log
        val _ = composeRule.onNodeWithTag("rlva_clear_log_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rlva_clear_log_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.session.rlvaAuditLog.value.isEmpty())
    }

    @Test
    fun activeLocksTabFormatsActiveExceptionsWithAddAndRestrictionsWithN() {
        val host = createHost("rlva_hub_exception_formatting_prefs")
        host.setRlvaEnabled(true)

        val collarId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val friendId = UUID.fromString("40000000-0000-4000-8000-000000000099")
        val _ = host.session.rlva.processCommand(
            collarId,
            "Obsidian Collar v4",
            "@sendim=n,sendim:$friendId=add,camdistmax:0=add",
        )
        host.session.setRlvaEnabled(true)

        val restrictions = host.session.rlvaRestrictions.value
        val sendImRestriction = restrictions.first { it.behaviour == "sendim" && !it.isException }
        val sendImException = restrictions.first { it.behaviour == "sendim" && it.isException }
        val camDistRestriction = restrictions.first { it.behaviour == "camdistmax" && !it.isException }
        assertEquals("@sendim=n", formatRlvaRestrictionCode(sendImRestriction))
        assertEquals("@sendim:$friendId=add", formatRlvaRestrictionCode(sendImException))
        assertEquals("@camdistmax:0=n", formatRlvaRestrictionCode(camDistRestriction))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("(@sendim=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@sendim:$friendId=add)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@camdistmax:0=n)", substring = true).assertIsDisplayed()
    }

    @Test
    fun activeLocksTabShowsSetGroupDescriptionAndGuardChipWithEmergencyClear() {
        val host = createHost("rlva_hub_setgroup_prefs")
        host.setRlvaEnabled(true)

        val collarId = UUID.fromString("50000000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(collarId, "Obsidian Collar v4", "@setgroup=n")
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rlva_active_guards_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Group locked", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Lock Active Group", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@setgroup=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertTrue(host.session.rlva.canSetGroup())
        val _ = composeRule.onNodeWithTag("rlva_active_locks_empty").assertIsDisplayed()
    }

    @Test
    fun activeLocksTabShowsHoverTextDescriptionsAndGuardBadges() {
        val host = createHost("rlva_hub_hovertext_badges_prefs")
        host.setRlvaEnabled(true)

        val lockId = UUID.fromString("50000000-0000-4000-8000-000000000001")
        val targetId = UUID.fromString("50000000-0000-4000-8000-000000000099")
        val _ = host.session.rlva.processCommand(
            lockId,
            "Hovertext Controller",
            "@showhovertextworld=n,showhovertext:$targetId=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("World hovertext hidden", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hide World Hovertext", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hide Hovertext", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@showhovertextworld=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@showhovertext:$targetId=n)", substring = true).assertIsDisplayed()

        // Switching to @showhovertexthud=n shows HUD hovertext badge and description.
        val _ = host.session.rlva.processCommand(lockId, "Hovertext Controller", "@clear")
        val _ = host.session.rlva.processCommand(lockId, "Hovertext Controller", "@showhovertexthud=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("HUD hovertext hidden", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hide HUD Hovertext", substring = true).assertIsDisplayed()

        // Switching to @showhovertextall=n shows unified Hovertext hidden badge and description.
        val _ = host.session.rlva.processCommand(lockId, "Hovertext Controller", "@clear")
        val _ = host.session.rlva.processCommand(lockId, "Hovertext Controller", "@showhovertextall=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Hovertext hidden", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hide All Hovertext", substring = true).assertIsDisplayed()
    }

    @Test
    fun everySupportedRestrictionBehaviourHasNonGenericDescription() {
        val unmapped = SUPPORTED_RESTRICTION_BEHAVIOURS
            .filter { rlvaRestrictionDescriptionRes(it) == R.string.social_rlva_desc_generic }
            .sorted()
        assertTrue(
            "Every behaviour in SUPPORTED_RESTRICTION_BEHAVIOURS must map to a dedicated description, missing: $unmapped",
            unmapped.isEmpty(),
        )
        assertEquals(R.string.social_rlva_desc_generic, rlvaRestrictionDescriptionRes("unknown_future_behaviour"))
        assertEquals(R.string.social_rlva_desc_generic, rlvaRestrictionDescriptionRes("   "))
    }

    @Test
    fun secSuffixNormalizationResolvesSameDescriptionAsBaseBehaviour() {
        val secBehaviours = SUPPORTED_RESTRICTION_BEHAVIOURS.filter { it.endsWith("_sec") }
        assertTrue("Expected *_sec behaviours in SUPPORTED_RESTRICTION_BEHAVIOURS", secBehaviours.isNotEmpty())
        for (secBehaviour in secBehaviours) {
            val baseBehaviour = secBehaviour.removeSuffix("_sec")
            val secRes = rlvaRestrictionDescriptionRes(secBehaviour)
            val baseRes = rlvaRestrictionDescriptionRes(baseBehaviour)
            assertNotEquals(R.string.social_rlva_desc_generic, secRes)
            assertEquals("Expected $secBehaviour to match $baseBehaviour", baseRes, secRes)
            assertEquals(
                "Expected whitespace/case normalization for $secBehaviour",
                baseRes,
                rlvaRestrictionDescriptionRes("  ${secBehaviour.uppercase()}  "),
            )
        }
    }

    @Test
    fun activeLocksTabShowsModernRestrictionFlagsAndDescriptions() {
        val host = createHost("rlva_hub_modern_flags_prefs")
        host.setRlvaEnabled(true)
        val lockId = UUID.fromString("60000000-0000-4000-8000-000000000001")

        fun summaryText(): String = composeRule
            .onNodeWithTag("rlva_active_guards_summary")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }

        val _ = host.session.rlva.processCommand(
            lockId,
            "Modern Guard Controller",
            "@viewtexture=n,share=n,rez=n,edit_sec=n,pay=n,buy=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val firstSummary = summaryText()
        assertTrue(firstSummary.contains("Textures locked"))
        assertTrue(firstSummary.contains("Sharing locked"))
        assertTrue(firstSummary.contains("Rezzing locked"))
        assertTrue(firstSummary.contains("Editing locked"))
        assertTrue(firstSummary.contains("Payments locked"))
        assertTrue(firstSummary.contains("Purchases locked"))
        val _ = composeRule.onNodeWithText("Block Editing Objects", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@edit_sec=n)", substring = true).assertIsDisplayed()

        // Verify @interact=n, outfit/unshared locks, and folder-scoped @sharedwear/@sharedunwear locks.
        val _ = host.session.rlva.processCommand(lockId, "Modern Guard Controller", "@clear")
        val _ = host.session.rlva.processCommand(
            lockId,
            "Modern Guard Controller",
            "@interact=n,defaultwear=n,unsharedwear=n,unsharedunwear=n,sharedwear:outfits=n,sharedunwear:outfits=n",
        )
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val secondSummary = summaryText()
        assertTrue(secondSummary.contains("Interaction locked"))
        assertTrue(secondSummary.contains("Default wear locked"))
        assertTrue(secondSummary.contains("Unshared wear locked"))
        assertTrue(secondSummary.contains("Unshared unwear locked"))
        assertTrue(secondSummary.contains("Shared wear locked"))
        assertTrue(secondSummary.contains("Shared unwear locked"))
        val _ = composeRule.onNodeWithText("Block Wearing Shared Folders", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Block Removing Shared Folders", substring = true).assertIsDisplayed()
    }

    @Test
    fun activeLocksTabUpdatesWhenResolvedThisFolderLockEmitsAndRejectsStaleLockAfterClear() {
        val host = createHost("rlva_hub_this_folder_lock_prefs")
        host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        // Initially empty before any @*this folder lock resolves.
        val _ = composeRule.onNodeWithTag("rlva_active_locks_empty").assertIsDisplayed()

        // Issue @detachthis=n, resolve it to CollarSet, and publish the updated _rlvaRestrictions StateFlow.
        val collarId = UUID.fromString("60000000-0000-4000-8000-000000000001")
        val lockEffect = host.session.rlva
            .processCommand(collarId, "Obsidian Collar v4", "@detachthis=n")
            .single() as RlvaEffect.SharedFolderThisLock
        assertTrue(
            host.session.rlva.applyResolvedThisFolderLock(
                objectId = collarId,
                sourceBehaviour = lockEffect.behaviour,
                sourceOption = lockEffect.option,
                canonicalBehaviour = lockEffect.canonicalBehaviour,
                resolvedPaths = listOf("CollarSet"),
                param = lockEffect.param,
                globalEpoch = lockEffect.globalEpoch,
                objectEpoch = lockEffect.objectEpoch,
                commandSeq = lockEffect.commandSeq,
            ),
        )
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        // Safety Hub updates live to display the newly resolved canonical folder lock.
        val _ = composeRule.onNodeWithText("Obsidian Collar v4", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@detach:collarset=n)", substring = true).assertIsDisplayed()

        // Emergency clear removes the lock and prevents the stale effect from re-inserting it.
        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rlva_active_locks_empty").assertIsDisplayed()
        assertFalse(
            host.session.rlva.applyResolvedThisFolderLock(
                objectId = collarId,
                sourceBehaviour = lockEffect.behaviour,
                sourceOption = lockEffect.option,
                canonicalBehaviour = lockEffect.canonicalBehaviour,
                resolvedPaths = listOf("CollarSet"),
                param = lockEffect.param,
                globalEpoch = lockEffect.globalEpoch,
                objectEpoch = lockEffect.objectEpoch,
                commandSeq = lockEffect.commandSeq,
            ),
        )
        assertTrue(host.session.rlvaRestrictions.value.isEmpty())
    }

    @Test
    fun activeLocksTabShowsChatImAndNametagSummaryFlagsWithoutDuplication() {
        val host = createHost("rlva_hub_chat_im_nametag_prefs")
        host.setRlvaEnabled(true)
        val lockId = UUID.fromString("70000000-0000-4000-8000-000000000001")

        fun summaryText(): String = composeRule
            .onNodeWithTag("rlva_active_guards_summary")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }

        val _ = host.session.rlva.processCommand(
            lockId,
            "Chat Controller",
            "@sendchat=n,recvchat=n,sendim=n,recvim=n,startim=n,emote=n,recvemote=n," +
                "sendgesture=n,chatshout=n,chatnormal=n,chatwhisper=n,redirchat:1234=n,rediremote:5678=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val chatSummary = summaryText()
        assertTrue(chatSummary.contains("Chat send locked"))
        assertTrue(chatSummary.contains("Chat receive locked"))
        assertTrue(chatSummary.contains("IM send locked"))
        assertTrue(chatSummary.contains("IM receive locked"))
        assertTrue(chatSummary.contains("Start IM locked"))
        assertTrue(chatSummary.contains("Emotes locked"))
        assertTrue(chatSummary.contains("Emote receive locked"))
        assertTrue(chatSummary.contains("Gestures locked"))
        assertTrue(chatSummary.contains("Shout locked"))
        assertTrue(chatSummary.contains("Normal chat locked"))
        assertTrue(chatSummary.contains("Whisper locked"))
        assertTrue(chatSummary.contains("Chat redirected"))
        assertTrue(chatSummary.contains("Emotes redirected"))

        // @shownametags=n alone renders Nametags hidden.
        val _ = host.session.rlva.processCommand(lockId, "Chat Controller", "@clear")
        val _ = host.session.rlva.processCommand(lockId, "Chat Controller", "@shownametags=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val nametagOnlySummary = summaryText()
        assertTrue(nametagOnlySummary.contains("Nametags hidden"))
        assertFalse(nametagOnlySummary.contains("Names hidden"))

        // @shownames=n implies @shownametags=n and must not duplicate Nametags hidden.
        val _ = host.session.rlva.processCommand(lockId, "Chat Controller", "@shownames=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val namesSummary = summaryText()
        assertTrue(namesSummary.contains("Names hidden"))
        assertFalse(namesSummary.contains("Nametags hidden"))
    }

    @Test
    fun activeLocksTabShowsTeleportOutfitAndAttachmentSummaryFlags() {
        val host = createHost("rlva_hub_tp_outfit_attach_prefs")
        host.setRlvaEnabled(true)
        val lockId = UUID.fromString("70000000-0000-4000-8000-000000000002")

        fun summaryText(): String = composeRule
            .onNodeWithTag("rlva_active_guards_summary")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }

        val _ = host.session.rlva.processCommand(
            lockId,
            "Travel Controller",
            "@tplm=n,tploc=n,tprequest=n,standtp=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val tpSummary = summaryText()
        assertTrue(tpSummary.contains("Landmark TP locked"))
        assertTrue(tpSummary.contains("Location TP locked"))
        assertTrue(tpSummary.contains("TP requests blocked"))
        assertTrue(tpSummary.contains("Return on stand"))

        // Outfit and attachment locks alone must render the active-guards summary banner.
        val _ = host.session.rlva.processCommand(lockId, "Travel Controller", "@clear")
        val _ = host.session.rlva.processCommand(
            lockId,
            "Wardrobe Controller",
            "@detach=n,remattach=n,addattach=n,addoutfit=n,remoutfit=n",
        )
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val outfitSummary = summaryText()
        assertTrue(outfitSummary.contains("Detach locked"))
        assertTrue(outfitSummary.contains("Remove attach locked"))
        assertTrue(outfitSummary.contains("Add attach locked"))
        assertTrue(outfitSummary.contains("Add outfit locked"))
        assertTrue(outfitSummary.contains("Remove outfit locked"))
    }

    @Test
    fun activeLocksTabShowsScopedTouchEditCameraAndFallbackSummaryFlags() {
        val host = createHost("rlva_hub_scoped_touch_edit_camera_prefs")
        host.setRlvaEnabled(true)
        val lockId = UUID.fromString("70000000-0000-4000-8000-000000000003")
        val targetId = UUID.fromString("70000000-0000-4000-8000-000000000099")

        fun summaryText(): String = composeRule
            .onNodeWithTag("rlva_active_guards_summary")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }

        val _ = host.session.rlva.processCommand(
            lockId,
            "Interaction Controller",
            "@touchworld=n,touchattachself=n,touchattachother=n,touchthis:$targetId=n,editworld=n,editattach=n,editobj:$targetId=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val scopedSummary = summaryText()
        assertTrue(scopedSummary.contains("World touch locked"))
        assertTrue(scopedSummary.contains("Self attach touch locked"))
        assertTrue(scopedSummary.contains("Other attach touch locked"))
        assertTrue(scopedSummary.contains("Object touch locked"))
        assertTrue(scopedSummary.contains("World edit locked"))
        assertTrue(scopedSummary.contains("Attach edit locked"))
        assertTrue(scopedSummary.contains("Object edit locked"))

        // Broad @edit=n and @touchattach=n must not duplicate narrower scoped flags.
        val _ = host.session.rlva.processCommand(lockId, "Interaction Controller", "@edit=n,touchattach=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val broadSummary = summaryText()
        assertTrue(broadSummary.contains("Editing locked"))
        assertFalse(broadSummary.contains("World edit locked"))
        assertFalse(broadSummary.contains("Attach edit locked"))
        assertTrue(broadSummary.contains("Attach touch locked"))
        assertFalse(broadSummary.contains("Self attach touch locked"))
        assertFalse(broadSummary.contains("Other attach touch locked"))

        // Camera zoom, FOV, avatar distance, and texture override locks.
        val _ = host.session.rlva.processCommand(lockId, "Interaction Controller", "@clear")
        val _ = host.session.rlva.processCommand(
            lockId,
            "Camera Controller",
            "@camzoommin:1.5=n,camzoommax:2.5=n,setcam_fovmin:0.5236=n,setcam_fovmax:1.0472=n,camavdist:5=n,camtextures=n",
        )
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val cameraSummary = summaryText()
        assertTrue(cameraSummary.contains("Zoom ≥ 1.50x"))
        assertTrue(cameraSummary.contains("Zoom ≤ 2.50x"))
        assertTrue(cameraSummary.contains("FOV ≥ 30°"))
        assertTrue(cameraSummary.contains("FOV ≤ 60°"))
        assertTrue(cameraSummary.contains("Avatars ≤ 5.0 m"))
        assertTrue(cameraSummary.contains("Cam textures overridden"))

        // Directional restriction without a dedicated global query still shows the fallback banner.
        val _ = host.session.rlva.processCommand(lockId, "Camera Controller", "@clear")
        val _ = host.session.rlva.processCommand(lockId, "Directional Controller", "@recvchatfrom:$targetId=n")
        host.session.setRlvaEnabled(true)
        composeRule.waitForIdle()

        val fallbackSummary = summaryText()
        assertTrue(fallbackSummary.contains("Restriction active"))
    }

    @Test
    fun setcamAvdistAndSetcamTexturesAliasesMapToExistingDescriptionsAndRenderInSafetyHub() {
        assertEquals(
            rlvaRestrictionDescriptionRes("camavdist"),
            rlvaRestrictionDescriptionRes("setcam_avdist"),
        )
        assertEquals(
            rlvaRestrictionDescriptionRes("camtextures"),
            rlvaRestrictionDescriptionRes("setcam_textures"),
        )
        assertEquals(
            rlvaRestrictionDescriptionRes("camavdist"),
            rlvaRestrictionDescriptionRes("  SETCAM_AVDIST  "),
        )
        assertEquals(
            rlvaRestrictionDescriptionRes("camtextures"),
            rlvaRestrictionDescriptionRes("  SETCAM_TEXTURES  "),
        )

        val host = createHost("rlva_hub_setcam_aliases_prefs")
        host.setRlvaEnabled(true)
        val lockId = UUID.fromString("60000000-0000-4000-8000-000000000099")
        val _ = host.session.rlva.processCommand(
            lockId,
            "Alias Camera Controller",
            "@setcam_avdist:5=n,setcam_textures=n",
        )
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RlvaAuditSheet(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val summaryText = composeRule
            .onNodeWithTag("rlva_active_guards_summary")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        assertTrue(summaryText.contains("Avatars ≤ 5.0 m"))
        assertTrue(summaryText.contains("Cam textures overridden"))
        val _ = composeRule.onNodeWithText("(@setcam_avdist:5=n)", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("(@setcam_textures=n)", substring = true).assertIsDisplayed()
    }
}
