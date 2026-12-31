package app.linkpoint.viewer.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NavigationLayoutSettingsTest {

    @Test
    fun normalizationDropsUnknownCollapsesDuplicatesAppendsMissingAndProtectsRecoveryDestinations() {
        val raw = NavigationLayoutSettings(
            destinationOrder = listOf(
                "  GROUPS  ",
                "unknown_tab",
                "people", // alias -> friends
                "groups", // duplicate
                "area_search", // alias -> objects
                "wallet", // alias -> transactions
                "blocked", // alias -> mute_list
                "settings", // alias -> more
                "",
            ),
            hiddenDestinationKeys = setOf(
                "world", // protected -> must be stripped
                "more", // protected -> must be stripped
                "settings", // alias for protected more -> must be stripped
                "groups",
                "unknown_hidden",
            ),
            compactPrimarySlots = 99,
        )

        val normalized = raw.normalized()

        assertEquals(12, normalized.destinationOrder.size)
        assertEquals(NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(), normalized.destinationOrder.toSet())
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_OBJECTS,
                NavigationLayoutSettings.KEY_TRANSACTIONS,
                NavigationLayoutSettings.KEY_MUTE_LIST,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_OUTFITS,
                NavigationLayoutSettings.KEY_PARCEL,
            ),
            normalized.destinationOrder,
        )
        assertEquals(NavigationLayoutSettings.KEY_GROUPS, NavigationLayoutSettings.normalizeKey("  Groups  "))
        assertEquals(setOf(NavigationLayoutSettings.KEY_GROUPS), normalized.hiddenDestinationKeys)
        assertFalse(normalized.isHidden(NavigationLayoutSettings.KEY_WORLD))
        assertFalse(normalized.isHidden(NavigationLayoutSettings.KEY_MORE))
        assertEquals(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS, normalized.compactPrimarySlots)

        val compact = normalized.compactDestinationOrder()
        assertEquals(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS, compact.size)
        assertTrue("World must stay reachable in compact bar", NavigationLayoutSettings.KEY_WORLD in compact)
        assertTrue("More (Settings) must stay reachable in compact bar", NavigationLayoutSettings.KEY_MORE in compact)
    }

    @Test
    fun defaultCompactDestinationOrderMatchesNavDestinationCompactItemsAndExcludesRadarAndGroups() {
        val defaultSettings = NavigationLayoutSettings.DEFAULT
        assertEquals(12, defaultSettings.destinationOrder.size)
        assertTrue(NavigationLayoutSettings.KEY_GROUPS in defaultSettings.destinationOrder)
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            defaultSettings.compactDestinationOrder(),
        )
        assertFalse(NavigationLayoutSettings.KEY_RADAR in defaultSettings.compactDestinationOrder())
        assertFalse(NavigationLayoutSettings.KEY_INVENTORY in defaultSettings.compactDestinationOrder())
        assertFalse(NavigationLayoutSettings.KEY_GROUPS in defaultSettings.compactDestinationOrder())
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_MORE,
            ),
            defaultSettings.withCompactPrimarySlots(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS).compactDestinationOrder(),
        )
    }

    @Test
    fun wideDestinationOrderAlwaysProjectsFiveSlotPrimarySliceIndependentOfCompactSlots() {
        val expectedDefault = listOf(
            NavigationLayoutSettings.KEY_CHAT,
            NavigationLayoutSettings.KEY_FRIENDS,
            NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutSettings.KEY_WORLD,
            NavigationLayoutSettings.KEY_MORE,
        )
        assertEquals(expectedDefault, NavigationLayoutSettings.DEFAULT.wideDestinationOrder())
        assertEquals(
            expectedDefault,
            NavigationLayoutSettings.DEFAULT.withCompactPrimarySlots(6).wideDestinationOrder(),
        )
        assertEquals(
            expectedDefault,
            NavigationLayoutSettings.DEFAULT.withCompactPrimarySlots(4).wideDestinationOrder(),
        )
        assertEquals(
            expectedDefault,
            NavigationLayoutSettings.DEFAULT.withHidden(NavigationLayoutSettings.KEY_OUTFITS, true).wideDestinationOrder(),
        )

        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.SOCIAL.toSettings().wideDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_OBJECTS,
                NavigationLayoutSettings.KEY_PARCEL,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.BUILDER.toSettings().wideDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.EXPLORER.toSettings().wideDestinationOrder(),
        )

        // Swapping two on-rail items updates order within the 5-slot slice without adding secondaries.
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutSettings.DEFAULT
                .swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_FRIENDS)
                .wideDestinationOrder(),
        )

        // Hiding an on-rail item promotes the next visible destination into the 5th slot.
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutSettings.DEFAULT
                .withHidden(NavigationLayoutSettings.KEY_MAP, true)
                .wideDestinationOrder(),
        )

        // Moving MORE before WORLD past slot 5 retains both in relative order.
        val moreBeforeWorldPastFive = NavigationLayoutSettings(
            destinationOrder = listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_OUTFITS,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            moreBeforeWorldPastFive.wideDestinationOrder(),
        )

        // Hiding all non-protected destinations reduces the wide slice to [world, more].
        val hiddenAllNonProtected = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            hiddenDestinationKeys = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(),
        )
        assertEquals(
            listOf(NavigationLayoutSettings.KEY_WORLD, NavigationLayoutSettings.KEY_MORE),
            hiddenAllNonProtected.wideDestinationOrder(),
        )
    }

    @Test
    fun compactDestinationOrderPreservesRelativeOrderForFourAndFiveSlotPresets() {
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.DEFAULT.toSettings().withCompactPrimarySlots(4).compactDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.DEFAULT.toSettings().withCompactPrimarySlots(5).compactDestinationOrder(),
        )

        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.SOCIAL.toSettings().withCompactPrimarySlots(4).compactDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.SOCIAL.toSettings().withCompactPrimarySlots(5).compactDestinationOrder(),
        )

        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_OBJECTS,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.BUILDER.toSettings().withCompactPrimarySlots(4).compactDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_OBJECTS,
                NavigationLayoutSettings.KEY_PARCEL,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.BUILDER.toSettings().withCompactPrimarySlots(5).compactDestinationOrder(),
        )

        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.EXPLORER.toSettings().withCompactPrimarySlots(4).compactDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_WORLD,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_INVENTORY,
                NavigationLayoutSettings.KEY_MORE,
            ),
            NavigationLayoutPreset.EXPLORER.toSettings().withCompactPrimarySlots(5).compactDestinationOrder(),
        )
    }

    @Test
    fun compactDestinationOrderPreservesCustomOrderWhenMorePrecedesWorld() {
        val bothPastSlots = NavigationLayoutSettings(
            destinationOrder = listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            compactPrimarySlots = 4,
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            bothPastSlots.compactDestinationOrder(),
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_GROUPS,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            bothPastSlots.withCompactPrimarySlots(5).compactDestinationOrder(),
        )

        val splitAcrossBoundary = NavigationLayoutSettings(
            destinationOrder = listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_MAP,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            compactPrimarySlots = 4,
        )
        assertEquals(
            listOf(
                NavigationLayoutSettings.KEY_CHAT,
                NavigationLayoutSettings.KEY_FRIENDS,
                NavigationLayoutSettings.KEY_MORE,
                NavigationLayoutSettings.KEY_WORLD,
            ),
            splitAcrossBoundary.compactDestinationOrder(),
        )
    }

    @Test
    fun moveUpMoveDownSwapHideAndPresetsProduceValidNormalizedLayouts() {
        val start = NavigationLayoutSettings.DEFAULT
        assertTrue(start.isDefault)
        assertEquals(NavigationLayoutPreset.DEFAULT, start.matchingPreset())

        val moved = start.moveUp(NavigationLayoutSettings.KEY_INVENTORY)
        assertEquals(3, moved.destinationOrder.indexOf(NavigationLayoutSettings.KEY_INVENTORY))
        assertEquals(4, moved.destinationOrder.indexOf(NavigationLayoutSettings.KEY_WORLD))
        assertNull(moved.matchingPreset())

        val movedBack = moved.moveDown(NavigationLayoutSettings.KEY_INVENTORY)
        assertEquals(start, movedBack)

        val swapped = start.swap(NavigationLayoutSettings.KEY_CHAT, NavigationLayoutSettings.KEY_GROUPS)
        assertEquals(NavigationLayoutSettings.KEY_GROUPS, swapped.destinationOrder[0])
        assertEquals(NavigationLayoutSettings.KEY_CHAT, swapped.destinationOrder[5])

        val hidden = swapped.toggleHidden(NavigationLayoutSettings.KEY_PARCEL)
        assertTrue(hidden.isHidden(NavigationLayoutSettings.KEY_PARCEL))
        assertFalse(NavigationLayoutSettings.KEY_PARCEL in hidden.visibleDestinationOrder())

        val attemptHideWorld = hidden.withHidden(NavigationLayoutSettings.KEY_WORLD, true)
        assertFalse(attemptHideWorld.isHidden(NavigationLayoutSettings.KEY_WORLD))
        val attemptHideMore = hidden.withHidden(NavigationLayoutSettings.KEY_MORE, true)
        assertFalse(attemptHideMore.isHidden(NavigationLayoutSettings.KEY_MORE))

        for (preset in NavigationLayoutPreset.entries) {
            val applied = hidden.withPreset(preset)
            assertEquals(preset, applied.matchingPreset())
            assertEquals(12, applied.destinationOrder.size)
            assertEquals(NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER.toSet(), applied.destinationOrder.toSet())
            assertTrue(NavigationLayoutSettings.KEY_GROUPS in applied.destinationOrder)
            assertTrue(NavigationLayoutSettings.KEY_WORLD in applied.compactDestinationOrder())
            assertTrue(NavigationLayoutSettings.KEY_MORE in applied.compactDestinationOrder())
        }
    }

    @Test
    fun firstReadMigratesLegacyCompactGroupsSlotAndClearsLegacyKey() {
        val cases = listOf(
            "MAP" to listOf("chat", "friends", "groups", "world", "more"),
            "FRIENDS" to listOf("chat", "groups", "map", "world", "more"),
            "INVENTORY" to listOf("chat", "friends", "map", "world", "more"),
            "CHAT" to listOf("groups", "friends", "map", "world", "more"),
        )
        for ((legacySlot, expectedCompact) in cases) {
            val sp = NavTestSharedPreferences()
            sp.edit().putString(KEY_COMPACT_GROUPS_SLOT, legacySlot).apply()
            val prefs = Prefs(sp)

            val migrated = prefs.navigationLayoutSettings
            assertEquals("Legacy slot $legacySlot must migrate into compact bar", expectedCompact, migrated.compactDestinationOrder())
            assertEquals("Legacy key must be cleared after migration", "", prefs.compactGroupsSlot)
            assertEquals("Migrated order must persist across reads", migrated, Prefs(sp).navigationLayoutSettings)
        }
    }

    @Test
    fun legacyCompactGroupsSlotDoesNotOverrideExistingCustomNavLayoutOrder() {
        val sp = NavTestSharedPreferences()
        val prefs = Prefs(sp)
        val explorer = NavigationLayoutPreset.EXPLORER.toSettings()
        prefs.navigationLayoutSettings = explorer
        // Simulate a stale legacy key still sitting in SharedPreferences
        sp.edit().putString(KEY_COMPACT_GROUPS_SLOT, "MAP").apply()

        assertEquals(explorer, prefs.navigationLayoutSettings)
    }

    @Test
    fun legacyBackupContainingCompactGroupsSlotMigratesCleanlyOnImport() {
        val sourceSp = NavTestSharedPreferences()
        sourceSp.edit().putString(KEY_COMPACT_GROUPS_SLOT, "FRIENDS").apply()
        val backup = Prefs(sourceSp).exportSettingsBackup(
            appVersion = "2.5.0",
            now = Instant.parse("2026-12-26T12:00:00Z"),
        )

        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val importResult = targetPrefs.importSettingsBackup(
            backup,
            setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 1)

        val migrated = targetPrefs.navigationLayoutSettings
        assertEquals(
            listOf("chat", "groups", "map", "world", "more"),
            migrated.compactDestinationOrder(),
        )
        assertEquals("", targetPrefs.compactGroupsSlot)
    }

    @Test
    fun prefsRoundTripsAndRegistersKeysInAppearanceUiForBackupRestoreAndReset() {
        val expectedKeys = listOf(
            KEY_NAV_LAYOUT_ORDER to PrefValueType.STRING,
            KEY_NAV_LAYOUT_HIDDEN to PrefValueType.STRING,
            KEY_NAV_LAYOUT_COMPACT_SLOTS to PrefValueType.INT,
        )
        for ((key, type) in expectedKeys) {
            assertFalse("Key $key must not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            val spec = PrefsKeyRegistry.resolve(key)
            assertNotNull("Key $key must be registered in PrefsKeyRegistry", spec)
            assertEquals(SettingsCategory.APPEARANCE_UI, spec?.category)
            assertEquals(type, spec?.valueType)
        }

        val sp = NavTestSharedPreferences()
        val prefs = Prefs(sp)
        val custom = NavigationLayoutPreset.BUILDER.toSettings()
            .toggleHidden(NavigationLayoutSettings.KEY_TRANSACTIONS)
            .withCompactPrimarySlots(6)

        prefs.navigationLayoutSettings = custom

        // Simulate app restart with a fresh Prefs instance backed by the same SharedPreferences
        val reloaded = Prefs(sp).navigationLayoutSettings
        assertEquals(custom, reloaded)

        // Verify settings backup & restore preserves NavigationLayoutSettings
        val backup = prefs.exportSettingsBackup(
            appVersion = "2.5.0",
            now = Instant.parse("2026-12-26T12:00:00Z"),
        )
        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val importResult = targetPrefs.importSettingsBackup(
            backup,
            setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 3)
        assertEquals(custom, targetPrefs.navigationLayoutSettings)

        // Verify category reset restores defaults
        val _ = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals(NavigationLayoutSettings.DEFAULT, targetPrefs.navigationLayoutSettings)
    }

    @Test
    fun backupWithoutHiddenTabsClearsStaleLocalHiddenTabsOnImport() {
        val sourceSp = NavTestSharedPreferences()
        val sourcePrefs = Prefs(sourceSp)
        val noHiddenLayout = NavigationLayoutPreset.SOCIAL.toSettings().withCompactPrimarySlots(6)
        sourcePrefs.navigationLayoutSettings = noHiddenLayout
        assertFalse(
            "Source store without hidden tabs should omit nav_layout_hidden_v1",
            sourceSp.contains(KEY_NAV_LAYOUT_HIDDEN),
        )
        val backup = sourcePrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.APPEARANCE_UI),
            now = Instant.parse("2026-12-28T12:00:00Z"),
        )
        assertFalse(
            "Backup without hidden tabs should omit nav_layout_hidden_v1",
            KEY_NAV_LAYOUT_HIDDEN in (backup.categories[SettingsCategory.APPEARANCE_UI] ?: emptyMap()),
        )

        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        targetPrefs.navigationLayoutSettings = NavigationLayoutPreset.BUILDER.toSettings()
            .withHidden(NavigationLayoutSettings.KEY_OUTFITS, true)
            .withHidden(NavigationLayoutSettings.KEY_PARCEL, true)
        assertTrue(targetSp.contains(KEY_NAV_LAYOUT_HIDDEN))

        val _ = targetPrefs.importSettingsBackup(backup, setOf(SettingsCategory.APPEARANCE_UI))

        assertFalse(
            "Stale nav_layout_hidden_v1 must be cleared on import",
            targetSp.contains(KEY_NAV_LAYOUT_HIDDEN),
        )
        assertFalse(targetSp.contains(KEY_COMPACT_GROUPS_SLOT))
        assertEquals(noHiddenLayout, targetPrefs.navigationLayoutSettings)
        assertTrue(targetPrefs.navigationLayoutSettings.hiddenDestinationKeys.isEmpty())
    }

    @Test
    fun legacyBackupContainingCompactGroupsSlotReplacesExistingNavLayoutOrderOnImport() {
        val legacySourceSp = NavTestSharedPreferences()
        legacySourceSp.edit().putString(KEY_COMPACT_GROUPS_SLOT, "MAP").apply()
        val legacyBackup = Prefs(legacySourceSp).exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.APPEARANCE_UI),
            now = Instant.parse("2026-12-28T12:00:00Z"),
        )

        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        targetPrefs.navigationLayoutSettings = NavigationLayoutPreset.EXPLORER.toSettings()
            .withHidden(NavigationLayoutSettings.KEY_TRANSACTIONS, true)
            .withCompactPrimarySlots(4)
        assertTrue(targetSp.contains(KEY_NAV_LAYOUT_ORDER))
        assertTrue(targetSp.contains(KEY_NAV_LAYOUT_HIDDEN))

        val importResult = targetPrefs.importSettingsBackup(
            legacyBackup,
            setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(importResult.appliedEntryCount >= 2)

        val expectedMigrated = NavigationLayoutSettings.DEFAULT.swap(
            NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutSettings.KEY_GROUPS,
        )
        assertFalse(
            "Legacy compact_groups_slot must be cleared after atomic migration",
            targetSp.contains(KEY_COMPACT_GROUPS_SLOT),
        )
        assertFalse(
            "Stale nav_layout_hidden_v1 must be cleared when restoring legacy backup",
            targetSp.contains(KEY_NAV_LAYOUT_HIDDEN),
        )
        assertEquals("", targetPrefs.compactGroupsSlot)
        assertEquals(expectedMigrated, targetPrefs.navigationLayoutSettings)
        assertEquals(
            listOf("chat", "friends", "groups", "world", "more"),
            targetPrefs.navigationLayoutSettings.compactDestinationOrder(),
        )
    }

    @Test
    fun appearanceUiBackupWithoutNavKeysResetsToDefaultAndRollbackRestoresPriorLayout() {
        val defaultSourceSp = NavTestSharedPreferences()
        val defaultBackup = Prefs(defaultSourceSp).exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.APPEARANCE_UI),
            now = Instant.parse("2026-12-28T12:00:00Z"),
        )
        assertTrue(
            "Default Appearance & UI backup should contain no nav layout keys",
            (defaultBackup.categories[SettingsCategory.APPEARANCE_UI] ?: emptyMap()).isEmpty(),
        )

        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val customized = NavigationLayoutPreset.BUILDER.toSettings()
            .withHidden(NavigationLayoutSettings.KEY_OUTFITS, true)
            .withCompactPrimarySlots(6)
        targetPrefs.navigationLayoutSettings = customized
        // Also seed a stale legacy key to verify all four keys are cleared.
        targetSp.edit().putString(KEY_COMPACT_GROUPS_SLOT, "CHAT").apply()

        val importResult = targetPrefs.importSettingsBackup(
            defaultBackup,
            setOf(SettingsCategory.APPEARANCE_UI),
        )

        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_ORDER))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_HIDDEN))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_COMPACT_SLOTS))
        assertFalse(targetSp.contains(KEY_COMPACT_GROUPS_SLOT))
        assertEquals(NavigationLayoutSettings.DEFAULT, targetPrefs.navigationLayoutSettings)

        // Rollback must restore the exact prior customized layout.
        targetPrefs.restoreSettingsRollback(importResult.rollbackSnapshot)
        assertEquals(customized, targetPrefs.navigationLayoutSettings)
    }

    @Test
    fun partialAndNonAppearanceUiImportsReconcileSafely() {
        val targetSp = NavTestSharedPreferences()
        val targetPrefs = Prefs(targetSp)
        val customized = NavigationLayoutPreset.SOCIAL.toSettings()
            .withHidden(NavigationLayoutSettings.KEY_PARCEL, true)
            .withCompactPrimarySlots(4)
        targetPrefs.navigationLayoutSettings = customized

        // Importing a different category must leave navigation layout untouched.
        val socialAoBackup = Prefs(NavTestSharedPreferences()).exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.SOCIAL_AO),
            now = Instant.parse("2026-12-28T12:00:00Z"),
        )
        val _ = targetPrefs.importSettingsBackup(socialAoBackup, setOf(SettingsCategory.SOCIAL_AO))
        assertEquals(customized, targetPrefs.navigationLayoutSettings)

        // Importing a backup with an invalid legacy slot and no canonical keys resets to defaults.
        val invalidLegacyBackup = SettingsBackupDocument(
            schemaVersion = SettingsBackupCodec.CURRENT_SCHEMA_VERSION,
            exportedAtUtc = "2026-12-28T12:00:00Z",
            appVersion = "2.5.0",
            categories = mapOf(
                SettingsCategory.APPEARANCE_UI to mapOf(
                    KEY_COMPACT_GROUPS_SLOT to TypedPrefValue.StringVal("WORLD"),
                ),
            ),
        )
        val _ = targetPrefs.importSettingsBackup(invalidLegacyBackup, setOf(SettingsCategory.APPEARANCE_UI))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_ORDER))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_HIDDEN))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_COMPACT_SLOTS))
        assertFalse(targetSp.contains(KEY_COMPACT_GROUPS_SLOT))
        assertEquals(NavigationLayoutSettings.DEFAULT, targetPrefs.navigationLayoutSettings)

        // Importing a partial canonical backup with empty order + valid legacy slot + protected/corrupt hidden keys
        // applies the legacy swap, strips protected keys, and clamps compact slots.
        val hybridBackup = SettingsBackupDocument(
            schemaVersion = SettingsBackupCodec.CURRENT_SCHEMA_VERSION,
            exportedAtUtc = "2026-12-28T12:00:00Z",
            appVersion = "2.5.0",
            categories = mapOf(
                SettingsCategory.APPEARANCE_UI to mapOf(
                    KEY_NAV_LAYOUT_ORDER to TypedPrefValue.StringVal(""),
                    KEY_NAV_LAYOUT_HIDDEN to TypedPrefValue.StringVal("world,more,unknown_tab"),
                    KEY_NAV_LAYOUT_COMPACT_SLOTS to TypedPrefValue.IntVal(99),
                    KEY_COMPACT_GROUPS_SLOT to TypedPrefValue.StringVal("INVENTORY"),
                ),
            ),
        )
        val _ = targetPrefs.importSettingsBackup(hybridBackup, setOf(SettingsCategory.APPEARANCE_UI))
        assertFalse(targetSp.contains(KEY_NAV_LAYOUT_HIDDEN))
        assertFalse(targetSp.contains(KEY_COMPACT_GROUPS_SLOT))
        assertEquals(
            NavigationLayoutSettings.DEFAULT
                .swap(NavigationLayoutSettings.KEY_INVENTORY, NavigationLayoutSettings.KEY_GROUPS)
                .withCompactPrimarySlots(NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS),
            targetPrefs.navigationLayoutSettings,
        )
    }

    @Test
    fun withLegacyCompactGroupsSlotSwapsOnlyDefaultLayoutWithValidSwappableSlot() {
        val defaultSettings = NavigationLayoutSettings.DEFAULT

        val cases = listOf(
            "CHAT" to NavigationLayoutSettings.KEY_CHAT,
            "FRIENDS" to NavigationLayoutSettings.KEY_FRIENDS,
            "people" to NavigationLayoutSettings.KEY_FRIENDS,
            "  map  " to NavigationLayoutSettings.KEY_MAP,
            "INVENTORY" to NavigationLayoutSettings.KEY_INVENTORY,
        )
        for ((rawSlot, expectedKey) in cases) {
            val effective = defaultSettings.withLegacyCompactGroupsSlot(rawSlot)
            assertEquals(
                "Expected Groups swapped with $expectedKey for rawSlot='$rawSlot'",
                defaultSettings.swap(expectedKey, NavigationLayoutSettings.KEY_GROUPS),
                effective,
            )
            assertFalse(effective.isDefault)
            assertNull(effective.matchingPreset())
        }

        // Blank, null, non-swappable, and unknown slots must leave DEFAULT unchanged.
        for (ignored in listOf(null, "", "   ", "WORLD", "MORE", "OUTFITS", "UNKNOWN")) {
            assertEquals(defaultSettings, defaultSettings.withLegacyCompactGroupsSlot(ignored))
        }

        // Custom / non-default layouts take precedence over legacy compactGroupsSlot.
        val explorer = NavigationLayoutPreset.EXPLORER.toSettings()
        assertEquals(explorer, explorer.withLegacyCompactGroupsSlot("INVENTORY"))
        val reducedSlots = defaultSettings.withCompactPrimarySlots(4)
        assertEquals(reducedSlots, reducedSlots.withLegacyCompactGroupsSlot("MAP"))
    }
}

private class NavTestSharedPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = values?.toSet()
                val _ = removals.remove(key)
            }
        }
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) {
                pending[key] = value
                val _ = removals.remove(key)
            }
        }
        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) {
                val _ = removals.add(key)
                val _ = pending.remove(key)
            }
        }
        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true
            pending.clear()
            removals.clear()
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clearAll) map.clear()
            for (k in removals) {
                val _ = map.remove(k)
            }
            for ((k, v) in pending) {
                if (v == null) {
                    val _ = map.remove(k)
                } else {
                    map[k] = v
                }
            }
        }
    }
}
