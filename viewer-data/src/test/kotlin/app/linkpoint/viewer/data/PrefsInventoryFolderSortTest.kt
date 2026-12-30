package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsInventoryFolderSortTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inventoryFolderSortPrefsDefaultToTrueAndPersistBooleanToggles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("prefs_inventory_folder_sort_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)

        assertTrue(prefs.inventorySortSystemFoldersToTop)
        assertTrue(prefs.inventoryAlwaysSortFoldersByName)

        prefs.inventorySortSystemFoldersToTop = false
        prefs.inventoryAlwaysSortFoldersByName = false

        val reloaded = Prefs(sp)
        assertFalse(reloaded.inventorySortSystemFoldersToTop)
        assertFalse(reloaded.inventoryAlwaysSortFoldersByName)

        reloaded.inventorySortSystemFoldersToTop = true
        assertTrue(Prefs(sp).inventorySortSystemFoldersToTop)
        assertFalse(Prefs(sp).inventoryAlwaysSortFoldersByName)
    }

    @Test
    fun inventoryFolderSortKeysAreRegisteredUnderAppearanceUiAsBoolean() {
        val byKey = PrefsKeyRegistry.EXACT_KEYS.associateBy { it.key }
        val systemTopSpec = byKey[Prefs.KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP]
        val alwaysNameSpec = byKey[Prefs.KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME]

        assertNotNull(systemTopSpec)
        assertEquals(SettingsCategory.APPEARANCE_UI, systemTopSpec?.category)
        assertEquals(PrefValueType.BOOLEAN, systemTopSpec?.valueType)

        assertNotNull(alwaysNameSpec)
        assertEquals(SettingsCategory.APPEARANCE_UI, alwaysNameSpec?.category)
        assertEquals(PrefValueType.BOOLEAN, alwaysNameSpec?.valueType)

        val emptyFolderSpec = byKey[Prefs.KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY]
        assertNotNull(emptyFolderSpec)
        assertEquals(SettingsCategory.APPEARANCE_UI, emptyFolderSpec?.category)
        assertEquals(PrefValueType.STRING, emptyFolderSpec?.valueType)
    }

    @Test
    fun inventoryEmptyFolderVisibilityDefaultsToAlwaysShowAndPersists() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("prefs_inventory_empty_folder_visibility_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp)

        assertEquals("always_show", Prefs.DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY)
        assertEquals(Prefs.DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY, prefs.inventoryEmptyFolderVisibility)

        prefs.inventoryEmptyFolderVisibility = "hide_empty"
        assertEquals("hide_empty", Prefs(sp).inventoryEmptyFolderVisibility)

        prefs.inventoryEmptyFolderVisibility = "show_empty_system"
        assertEquals("show_empty_system", Prefs(sp).inventoryEmptyFolderVisibility)

        prefs.inventoryEmptyFolderVisibility = "always_show"
        assertEquals("always_show", Prefs(sp).inventoryEmptyFolderVisibility)
    }
}
