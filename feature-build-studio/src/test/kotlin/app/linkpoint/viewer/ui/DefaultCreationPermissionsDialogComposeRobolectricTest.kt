package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.CreationPermissionCategory
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests for [DefaultCreationPermissionsDialog] and the
 * `Default Permissions` entry chip in [BuildStudioCreateTab].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class DefaultCreationPermissionsDialogComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dialogEnforcesCopyTransferInvariantAcrossCategoriesAndSupportsResetAndSave() {
        var savedResult: DefaultCreationPermissions? = null
        var dismissed = false
        val initial = DefaultCreationPermissions(
            uploads = CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
                shareWithGroup = true,
                allowEveryoneCopy = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DefaultCreationPermissionsDialog(
                    permissions = initial,
                    onDismiss = { dismissed = true },
                    onSave = { savedResult = it },
                    initialCategory = CreationPermissionCategory.UPLOADS,
                )
            }
        }

        // Verify all 6 categories exist and have >= 48dp touch targets.
        for (category in CreationPermissionCategory.entries) {
            composeRule.onNodeWithTag("default_perms_category_${category.storageKey}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }

        // Uploads starts with Modify=off, Copy=on, Transfer=off, ShareGroup=on, EveryoneCopy=off.
        composeRule.onNodeWithTag("default_perms_next_modify").assertIsOff()
        composeRule.onNodeWithTag("default_perms_next_copy").assertIsOn()
        composeRule.onNodeWithTag("default_perms_next_transfer").assertIsOff()
        composeRule.onNodeWithTag("default_perms_share_group").assertIsOn()
        composeRule.onNodeWithTag("default_perms_everyone_copy").assertIsOff()

        // Turning Copy off while Transfer is off must automatically enable Transfer.
        composeRule.onNodeWithTag("default_perms_next_copy").performClick()
        composeRule.onNodeWithTag("default_perms_next_copy").assertIsOff()
        composeRule.onNodeWithTag("default_perms_next_transfer").assertIsOn()

        // Turning Transfer off while Copy is off must automatically enable Copy.
        composeRule.onNodeWithTag("default_perms_next_transfer").performClick()
        composeRule.onNodeWithTag("default_perms_next_copy").assertIsOn()
        composeRule.onNodeWithTag("default_perms_next_transfer").assertIsOff()

        // Toggle Everyone Copy on and switch to Scripts category.
        composeRule.onNodeWithTag("default_perms_everyone_copy").performScrollTo().performClick()
        composeRule.onNodeWithTag("default_perms_everyone_copy").assertIsOn()

        composeRule.onNodeWithTag("default_perms_category_strip").performScrollTo()
        composeRule.onNodeWithTag("default_perms_category_scripts").performScrollTo().performClick()
        composeRule.onNodeWithTag("default_perms_next_modify").performScrollTo().assertIsOn()
        composeRule.onNodeWithTag("default_perms_next_modify").performClick()
        composeRule.onNodeWithTag("default_perms_next_modify").assertIsOff()

        // Save persists changes for both Uploads and Scripts.
        composeRule.onNodeWithTag("default_perms_save")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        val saved = savedResult
        assertNotNull(saved)
        assertFalse(saved!!.uploads.nextOwnerModify)
        assertTrue(saved.uploads.nextOwnerCopy)
        assertFalse(saved.uploads.nextOwnerTransfer)
        assertTrue(saved.uploads.shareWithGroup)
        assertTrue(saved.uploads.allowEveryoneCopy)
        assertFalse(saved.scripts.nextOwnerModify)
        assertFalse(dismissed)

        // Reset restores defaults.
        composeRule.onNodeWithTag("default_perms_reset")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("default_perms_next_modify").assertIsOn()

        // Cancel invokes onDismiss.
        composeRule.onNodeWithTag("default_perms_cancel")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(dismissed)
    }

    @Test
    fun buildStudioCreateTabChipOpensDialogAndPersistsUpdatedDefaults() {
        val fakeBackend = OfflineSceneBuildBackend(OfflineBuildStudioState())
        var currentPerms by mutableStateOf(DefaultCreationPermissions.DEFAULT)
        var lastStatus: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    BuildStudioCreateTab(
                        backend = fakeBackend,
                        selectedObject = null,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        defaultCreationPermissions = currentPerms,
                        onUpdateDefaultCreationPermissions = { transform ->
                            currentPerms = transform(currentPerms).sanitized()
                        },
                        onStatus = { msg, _ -> lastStatus = msg },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("build_default_permissions_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("default_creation_permissions_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("default_perms_share_group").performClick()
        composeRule.onNodeWithTag("default_perms_save").performClick()

        assertTrue(currentPerms.objects.shareWithGroup)
        assertEquals("Saved default creation permissions", lastStatus)
    }
}
