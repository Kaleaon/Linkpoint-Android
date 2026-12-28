package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GroupAdminUiContractTest {
    private fun resolveAppFile(relativePath: String): File = listOf(File(relativePath), File("app/$relativePath"), File("viewer-host/$relativePath"), File("../viewer-host/$relativePath")).firstOrNull { it.exists() } ?: File("app/$relativePath")

    @Test
    fun groupsScreenExposesFiveTabsWithScrollableTabRowAndAdminWiring() {
        val infoSource =
            listOf(
                "src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt",
                "src/main/kotlin/app/linkpoint/viewer/ui/GroupsScreen.kt",
                "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailView.kt",
                "src/main/kotlin/app/linkpoint/viewer/ui/GroupDetailItems.kt",
                "src/main/kotlin/app/linkpoint/viewer/ui/GroupsListAndDialogsHost.kt",
            ).joinToString("\n") { resolveAppFile(it).readText() }
        assertTrue(Regex("^(?=[\\s\\S]*ROLES)(?=[\\s\\S]*BANS)").containsMatchIn(infoSource))
        assertTrue(infoSource.contains("ThemedSegmentedSubViewBar("))
        assertTrue(infoSource.contains("scrollable = true"))
        assertTrue(Regex("^(?=[\\s\\S]*group_tab_roles)(?=[\\s\\S]*group_tab_bans)").containsMatchIn(infoSource))
        assertTrue(infoSource.contains("groupRolesTabContent("))
        assertTrue(infoSource.contains("groupBansTabContent("))
        assertTrue(infoSource.contains("EditGroupInfoDialog("))
        assertTrue(infoSource.contains("CreateGroupDialog("))
        assertTrue(infoSource.contains("AssignMemberRolesDialog("))
    }

    @Test
    fun groupAdminPanelsGatesActionsOnGroupPowersAndUsesThemedControls() {
        val adminSource = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        assertTrue(adminSource.contains("GroupPowers.GROUP_BAN_ACCESS"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_CREATE"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_DELETE"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_PROPERTIES"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_ASSIGN_MEMBER"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_REMOVE_MEMBER"))
        assertTrue(adminSource.contains("GroupPowers.ROLE_CHANGE_ACTIONS"))
        assertTrue(adminSource.contains("GroupPowers.GROUP_CHANGE_IDENTITY"))
        assertTrue(Regex("^(?=[\\s\\S]*ThemedButton\\()(?=[\\s\\S]*ThemedSwitchRow\\()").containsMatchIn(adminSource))
        assertTrue(adminSource.contains("ThemedTextField("))
        assertTrue(adminSource.contains("ThemedToolPanel("))
        assertTrue(adminSource.contains("ThemedChip("))
        assertTrue(adminSource.contains("DeleteRoleConfirmDialog"))
        assertTrue(adminSource.contains("BanConfirmDialog"))
        assertTrue(adminSource.contains("group_create_confirm_button"))
        assertFalse(Regex("""\bCircularProgressIndicator\b""").containsMatchIn(adminSource))
    }
}
