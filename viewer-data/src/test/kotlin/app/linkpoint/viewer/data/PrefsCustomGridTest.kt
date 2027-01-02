package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.audio.MediaFilterRulesCodec
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.scene.AssetBlacklistCodec
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.tools.AoCodec
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.Contact
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.PersistedHudEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

private class InMemorySharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()
    val getStringCalls = LinkedHashMap<String, Int>()
    var editCalls = 0
    var applyCalls = 0
    var getAllCalls = 0
    var containsCalls = 0

    override fun getAll(): MutableMap<String, *> {
        getAllCalls++
        return LinkedHashMap(data)
    }
    override fun getString(key: String?, defValue: String?): String? {
        if (key != null) {
            getStringCalls[key] = (getStringCalls[key] ?: 0) + 1
        }
        return (data[key] as? String) ?: defValue
    }

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean {
        containsCalls++
        return data.containsKey(key)
    }

    override fun edit(): SharedPreferences.Editor {
        editCalls++
        return object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
                if (value == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = value
                }
            }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (values == null) {
                    removals += key
                } else {
                    removals -= key
                    staged[key] = values.toSet()
                }
            }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
                removals -= key
                staged[key] = value
            }
            override fun remove(key: String): SharedPreferences.Editor = apply {
                staged.remove(key)
                removals += key
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                staged.clear()
                removals.clear()
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                applyCalls++
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                data.putAll(staged)
            }
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class PrefsCustomGridTest {

    @Test
    fun addingOrEditingExistingPinnedGridCannotReplaceOrDropItsFingerprint() {
        val prefs = Prefs(InMemorySharedPreferences())
        val pin = List(32) { "AA" }.joinToString(":")
        val grid = Grid(key = "custom-pinned-lan", label = "LAN", loginUrl = "https://192.168.1.42:9000/login", tlsFingerprintSha256 = pin)
        val _ = prefs.addCustomGrid(grid)
        for (replacement in listOf(grid.copy(tlsFingerprintSha256 = null), grid.copy(tlsFingerprintSha256 = List(32) { "BB" }.joinToString(":")), grid.copy(allowInsecureTls = true))) {
            assertTrue(runCatching { prefs.addCustomGrid(replacement) }.isFailure)
            assertTrue(runCatching { prefs.updateCustomGrid(grid.key, replacement) }.isFailure)
            assertEquals(pin, prefs.loadCustomGrids().single().tlsFingerprintSha256)
        }
    }

    @Test
    fun customGridsPersistDeduplicateAndResetActiveGridOnDelete() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
            gridInfoUrl = "http://craft.example.org:8002/get_grid_info",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )

        prefs.addCustomGrid(grid1)
        prefs.addCustomGrid(grid2)
        prefs.gridKey = grid1.key

        // Seed scoped MFA entries to verify cleanup only touches the deleted custom grid.
        val grid1MfaKey = AccountKey.mfaStorageKey(grid1.key, "Test Resident")
        val grid2MfaKey = AccountKey.mfaStorageKey(grid2.key, "Test Resident")
        val agniMfaKey = AccountKey.mfaStorageKey(Grid.AGNI.key, "Test Resident")
        sp.edit()
            .putString(grid1MfaKey, "enc-1")
            .putString(grid2MfaKey, "enc-2")
            .putString(agniMfaKey, "enc-agni")
            .apply()

        // Reload via fresh Prefs instance over same SharedPreferences.
        val reloaded = Prefs(sp).loadCustomGrids()
        assertEquals(listOf(grid1, grid2), reloaded)

        // Updating label for same loginUrl replaces in place instead of duplicating.
        val updatedGrid1 = grid1.copy(label = "Craft World Updated")
        assertEquals(listOf(grid2, updatedGrid1), prefs.addCustomGrid(updatedGrid1))

        // Deleting a non-selected custom grid preserves current gridKey.
        prefs.removeCustomGrid(grid2.key)
        assertEquals(grid1.key, prefs.gridKey)
        assertFalse(sp.contains(grid2MfaKey))
        assertTrue(sp.contains(grid1MfaKey))

        // Deleting the currently selected custom grid resets gridKey to Agni and removes its MFA keys.
        val remaining = prefs.removeCustomGrid(grid1.key)
        assertTrue(remaining.isEmpty())
        assertEquals(Grid.AGNI.key, prefs.gridKey)
        assertFalse(sp.contains(grid1MfaKey))
        assertTrue(sp.contains(agniMfaKey))
    }

    @Test
    fun cacheLimitUpTo100GbAndSavedPasswordKeysManageCleanly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        // Default is 2 GB (2048 MB), and max caps cleanly at 100 GiB (102,400 MB).
        assertEquals(2048, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 102_400
        assertEquals(102_400, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 500_000
        assertEquals(102_400, prefs.cacheTotalLimitMb)
        prefs.cacheTotalLimitMb = 10
        assertEquals(256, prefs.cacheTotalLimitMb)

        prefs.cacheLocationExternal = true
        assertTrue(prefs.cacheLocationExternal)

        // Verify custom grid deletion & clearAllSavedPasswords purge pwd:* without deleting mfa:*.
        val customGrid = Grid(
            key = LoginClient.customGridKey("http://examplegrid.org:8002/", "examplegrid"),
            label = "Example Grid",
            loginUrl = "http://examplegrid.org:8002/",
        )
        prefs.addCustomGrid(customGrid)
        val agniPwd = AccountKey.passwordStorageKey(Grid.AGNI.key, "Test Resident")
        val agniMfa = AccountKey.mfaStorageKey(Grid.AGNI.key, "Test Resident")
        val customPwd = AccountKey.passwordStorageKey(customGrid.key, "Test Resident")
        sp.edit()
            .putString(agniPwd, "cipher-pwd-1")
            .putString(agniMfa, "cipher-mfa-1")
            .putString(customPwd, "cipher-pwd-2")
            .apply()
        assertEquals(2, prefs.savedPasswordCount())

        prefs.removeCustomGrid(customGrid.key)
        assertFalse(sp.contains(customPwd))
        assertEquals(1, prefs.savedPasswordCount())

        prefs.clearAllSavedPasswords()
        assertEquals(0, prefs.savedPasswordCount())
        assertFalse(sp.contains(agniPwd))
        assertTrue(sp.contains(agniMfa))
    }

    @Test
    fun migratedPrefsSettersPersistAndClampValues() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        prefs.paletteKey = "amber"
        prefs.layoutKey = "pipboy"
        prefs.crtEffectsEnabled = false
        prefs.glassEffectsEnabled = false
        prefs.rememberedName = "Ada Lovelace"
        prefs.remember = false
        prefs.startLocation = "home"
        prefs.localGridEnabled = true
        prefs.localGridShareable = true
        prefs.masterMuted = true
        prefs.masterVolume = 1.5f
        prefs.soundOn = false
        prefs.soundVolume = -0.25f
        prefs.musicOn = false
        prefs.musicVolume = 0.42f
        prefs.mediaOn = false
        prefs.mediaVolume = 2.0f
        prefs.uiSoundsOn = false
        prefs.uiSoundsVolume = 0.35f
        prefs.earsAtCamera = false
        prefs.customMusicUrl = "  https://stream.example.org/live.mp3  "
        prefs.dynamicSkyIbl = false
        prefs.shadowDetail = 99
        prefs.glowOn = false
        prefs.mediaAutoPlayEnable = false
        prefs.mediaTentativeAutoPlay = false
        prefs.customCameraSnapRaw = "15|10|3.5|true"
        prefs.savePasswordEnabled = true
        prefs.setTosAccepted(Grid.AGNI.key, true)
        prefs.setTosAccepted("   ", true)
        prefs.rlvaEnabled = true
        prefs.vramBudgetMb = 4096
        prefs.maxAvatarComplexity = 10_000
        prefs.stereoPreviewEnabled = true
        prefs.gpuSkinningEnabled = false
        prefs.shadowResolutionScale = 3.0f
        prefs.xrIpdMm = 90f
        prefs.xrHeadTrackingEnabled = false
        prefs.inputConfigRaw = "{\"bindings\":[]}"
        prefs.bugAutoCaptureEnabled = false
        prefs.updateSkippedTag = "v2.1.0"
        prefs.updateLastCheckMs = 1_700_000_000_000L
        prefs.bugLastExitTimestampMs = 1_700_000_123_456L

        val contact = Contact(
            id = "00000000-0000-0000-0000-000000000001",
            name = "Test Resident",
            note = "Friend",
            savedAt = 100L,
            updatedAt = 200L,
        )
        prefs.saveContacts(listOf(contact))

        val firstDeviceId = prefs.deviceId
        assertTrue(firstDeviceId.isNotBlank())
        assertEquals(firstDeviceId, Prefs(sp).deviceId)

        val reloaded = Prefs(sp)
        assertEquals("amber", reloaded.paletteKey)
        assertEquals("pipboy", reloaded.layoutKey)
        assertFalse(reloaded.crtEffectsEnabled)
        assertFalse(reloaded.glassEffectsEnabled)
        assertEquals("Ada Lovelace", reloaded.rememberedName)
        assertFalse(reloaded.remember)
        assertEquals("home", reloaded.startLocation)
        assertTrue(reloaded.localGridEnabled)
        assertTrue(reloaded.localGridShareable)
        assertTrue(reloaded.masterMuted)
        assertEquals(1.0f, reloaded.masterVolume, 0.0001f)
        assertFalse(reloaded.soundOn)
        assertEquals(0.0f, reloaded.soundVolume, 0.0001f)
        assertFalse(reloaded.musicOn)
        assertEquals(0.42f, reloaded.musicVolume, 0.0001f)
        assertFalse(reloaded.mediaOn)
        assertEquals(1.0f, reloaded.mediaVolume, 0.0001f)
        assertFalse(reloaded.uiSoundsOn)
        assertEquals(0.35f, reloaded.uiSoundsVolume, 0.0001f)
        assertFalse(reloaded.earsAtCamera)
        assertEquals("https://stream.example.org/live.mp3", reloaded.customMusicUrl)
        assertFalse(reloaded.dynamicSkyIbl)
        assertEquals(2, reloaded.shadowDetail)
        assertFalse(reloaded.glowOn)
        assertFalse(reloaded.mediaAutoPlayEnable)
        assertFalse(reloaded.mediaTentativeAutoPlay)
        assertEquals("15|10|3.5|true", reloaded.customCameraSnapRaw)
        assertTrue(reloaded.savePasswordEnabled)
        assertTrue(reloaded.tosAccepted(Grid.AGNI.key))
        assertFalse(reloaded.tosAccepted("   "))
        assertTrue(reloaded.rlvaEnabled)
        assertEquals(1024, reloaded.vramBudgetMb)
        assertEquals(15_000, reloaded.maxAvatarComplexity)
        assertTrue(reloaded.stereoPreviewEnabled)
        assertFalse(reloaded.gpuSkinningEnabled)
        assertEquals(1.5f, reloaded.shadowResolutionScale, 0.0001f)
        assertEquals(74f, reloaded.xrIpdMm, 0.0001f)
        assertFalse(reloaded.xrHeadTrackingEnabled)
        assertEquals("{\"bindings\":[]}", reloaded.inputConfigRaw)
        assertFalse(reloaded.bugAutoCaptureEnabled)
        assertEquals("v2.1.0", reloaded.updateSkippedTag)
        assertEquals(1_700_000_000_000L, reloaded.updateLastCheckMs)
        assertEquals(1_700_000_123_456L, reloaded.bugLastExitTimestampMs)
        assertEquals(listOf(contact), reloaded.loadContacts())

        prefs.maxAvatarComplexity = 0
        assertEquals(0, Prefs(sp).maxAvatarComplexity)
        prefs.maxAvatarComplexity = -500
        assertEquals(0, Prefs(sp).maxAvatarComplexity)
        prefs.maxAvatarComplexity = 15_000
        assertEquals(15_000, Prefs(sp).maxAvatarComplexity)
        prefs.maxAvatarComplexity = 500_000
        assertEquals(350_000, Prefs(sp).maxAvatarComplexity)

        prefs.inputConfigRaw = null
        assertNull(reloaded.inputConfigRaw)
    }

    @Test
    fun legacyGridKeyMigratesToLocalAndPersists() {
        val sp = InMemorySharedPreferences()
        sp.data["grid"] = Grid.LEGACY_MOCK_KEY
        val prefs = Prefs(sp)

        assertEquals(Grid.LOCAL.key, prefs.gridKey)
        assertEquals(Grid.LOCAL.key, sp.data["grid"])
        assertEquals(1, sp.editCalls)
        assertEquals(1, sp.applyCalls)
    }

    @Test
    fun layoutKeyDefaultsToM3ExpressiveOnFreshInstallAndPreservesPolishedOnUpgrade() {
        // 1. Fresh install: returns m3_expressive and persists both M3 migration markers once
        val freshSp = InMemorySharedPreferences()
        val freshPrefs = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, freshPrefs.layoutKey)
        assertEquals(true, freshSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3])
        assertEquals(true, freshSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_PALETTE_MIGRATED_TO_M3])
        assertFalse(freshSp.contains(LayoutPackPrefsMigration.KEY_LAYOUT))
        assertEquals(1, freshSp.editCalls)

        // Repeated reads and relaunch before any other writes perform no redundant edits
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, freshPrefs.layoutKey)
        val freshRelaunched = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, freshRelaunched.layoutKey)
        assertEquals(1, freshSp.editCalls)

        // Fresh install saves another preference, reads layoutKey, then restarts -> stays m3_expressive
        freshPrefs.paletteKey = "material_design_dark"
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, freshPrefs.layoutKey)
        val freshReloaded = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, freshReloaded.layoutKey)

        // 2. Existing install with prior preferences and no explicit layout key -> migrates to polished
        val upgradeSp = InMemorySharedPreferences()
        upgradeSp.data["palette"] = "ink"
        val upgradePrefs = Prefs(upgradeSp)
        assertEquals("polished", upgradePrefs.layoutKey)
        assertEquals("polished", upgradeSp.data["layout"])

        // User can later switch to m3_expressive explicitly
        upgradePrefs.layoutKey = "m3_expressive"
        assertEquals("m3_expressive", Prefs(upgradeSp).layoutKey)

        // 3. Existing install with an explicit layout key -> preserves it untouched
        val explicitSp = InMemorySharedPreferences()
        explicitSp.data["palette"] = "ink"
        explicitSp.data["layout"] = "cyberpunk"
        val explicitPrefs = Prefs(explicitSp)
        assertEquals("cyberpunk", explicitPrefs.layoutKey)
    }

    @Test
    fun paletteKeyDefaultsToMaterialDesignDarkOnFreshInstallAndPreservesInkOnUpgrade() {
        // 1. Fresh install: returns material_design_dark and persists both M3 migration markers once
        val freshSp = InMemorySharedPreferences()
        val freshPrefs = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, freshPrefs.paletteKey)
        assertEquals(true, freshSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3])
        assertEquals(true, freshSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_PALETTE_MIGRATED_TO_M3])
        assertFalse(freshSp.contains(LayoutPackPrefsMigration.KEY_PALETTE))
        assertEquals(1, freshSp.editCalls)

        // Repeated reads and relaunch before any other writes perform no redundant edits
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, freshPrefs.paletteKey)
        val freshRelaunched = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, freshRelaunched.paletteKey)
        assertEquals(1, freshSp.editCalls)

        // Fresh install saves another preference, reads paletteKey, then restarts -> stays material_design_dark
        freshPrefs.layoutKey = "m3_expressive"
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, freshPrefs.paletteKey)
        val freshReloaded = Prefs(freshSp)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, freshReloaded.paletteKey)

        // 2. Existing install with prior preferences and no explicit palette key -> migrates to ink
        val upgradeSp = InMemorySharedPreferences()
        upgradeSp.data["layout"] = "polished"
        val upgradePrefs = Prefs(upgradeSp)
        assertEquals("ink", upgradePrefs.paletteKey)
        assertEquals("ink", upgradeSp.data["palette"])

        // User can later switch to material_design_dark explicitly
        upgradePrefs.paletteKey = "material_design_dark"
        assertEquals("material_design_dark", Prefs(upgradeSp).paletteKey)

        // 3. Existing install with an explicit palette key -> preserves it untouched
        val explicitSp = InMemorySharedPreferences()
        explicitSp.data["layout"] = "polished"
        explicitSp.data["palette"] = "vaporwave"
        val explicitPrefs = Prefs(explicitSp)
        assertEquals("vaporwave", explicitPrefs.paletteKey)
    }

    @Test
    fun freshInstallKeepsM3DefaultsAcrossColdStartAfterLoginWritesSentinelKeys() {
        val sp = InMemorySharedPreferences()

        // Session 1: cold start reads layout and palette before login writes sentinel keys
        val session1 = Prefs(sp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, session1.layoutKey)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, session1.paletteKey)

        // Normal login writes grid, remember, start, and name without re-reading layout/palette
        session1.gridKey = Grid.AGNI.key
        session1.remember = true
        session1.startLocation = "last"
        session1.rememberedName = "Ada Lovelace"

        // Session 2: cold start sees sentinel keys, but persisted M3 markers keep M3 defaults
        val session2 = Prefs(sp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, session2.layoutKey)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, session2.paletteKey)
        assertFalse(sp.contains(LayoutPackPrefsMigration.KEY_LAYOUT))
        assertFalse(sp.contains(LayoutPackPrefsMigration.KEY_PALETTE))
    }

    @Test
    fun freshInstallWithoutReadingLayoutOrPaletteKeepsM3DefaultsAcrossColdStart() {
        val sp = InMemorySharedPreferences()

        // Session 1: never reads layoutKey or paletteKey, only writes login sentinel keys
        val session1 = Prefs(sp)
        session1.gridKey = Grid.AGNI.key
        session1.remember = true
        session1.startLocation = "home"
        session1.rememberedName = "Grace Hopper"

        // Session 2: still keeps M3 defaults because Prefs init persisted both markers
        val session2 = Prefs(sp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, session2.layoutKey)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, session2.paletteKey)
    }

    @Test
    fun readLayoutAndPaletteKeysPersistMigrationMarkersOnEmptyReadsWhenStartedWithEmptyPrefs() {
        val sp = InMemorySharedPreferences()

        assertEquals(
            LayoutPackPrefsMigration.DEFAULT_LAYOUT_KEY,
            LayoutPackPrefsMigration.readLayoutKey(sp, startedWithEmptyPrefs = true),
        )
        assertEquals(true, sp.data[LayoutPackPrefsMigration.KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3])
        assertEquals(1, sp.editCalls)

        // Repeated read hits the persisted flag without extra writes
        assertEquals(
            LayoutPackPrefsMigration.DEFAULT_LAYOUT_KEY,
            LayoutPackPrefsMigration.readLayoutKey(sp, startedWithEmptyPrefs = true),
        )
        assertEquals(1, sp.editCalls)

        assertEquals(
            LayoutPackPrefsMigration.DEFAULT_PALETTE_KEY,
            LayoutPackPrefsMigration.readPaletteKey(sp, startedWithEmptyPrefs = true),
        )
        assertEquals(true, sp.data[LayoutPackPrefsMigration.KEY_DEFAULT_PALETTE_MIGRATED_TO_M3])
        assertEquals(2, sp.editCalls)

        // Repeated read hits the persisted flag without extra writes
        assertEquals(
            LayoutPackPrefsMigration.DEFAULT_PALETTE_KEY,
            LayoutPackPrefsMigration.readPaletteKey(sp, startedWithEmptyPrefs = true),
        )
        assertEquals(2, sp.editCalls)
    }

    @Test
    fun upgradingStoreWithOnlyGesturesEnabledPreservesPolishedAndInk() {
        val sp = InMemorySharedPreferences()
        sp.data[Prefs.KEY_GESTURES_ENABLED] = false

        val prefs = Prefs(sp)
        assertEquals(LayoutPackPrefsMigration.LEGACY_DEFAULT_LAYOUT_KEY, prefs.layoutKey)
        assertEquals(LayoutPackPrefsMigration.LEGACY_DEFAULT_PALETTE_KEY, prefs.paletteKey)
        assertEquals(LayoutPackPrefsMigration.LEGACY_DEFAULT_LAYOUT_KEY, sp.data[LayoutPackPrefsMigration.KEY_LAYOUT])
        assertEquals(LayoutPackPrefsMigration.LEGACY_DEFAULT_PALETTE_KEY, sp.data[LayoutPackPrefsMigration.KEY_PALETTE])
        assertEquals(0, sp.getAllCalls)
    }

    @Test
    fun freshInstallWritingOnlyGesturesEnabledKeepsM3DefaultsAcrossColdStart() {
        val sp = InMemorySharedPreferences()

        // Session 1: empty construction writes nothing; writing only gesturesEnabled persists both M3 markers
        val session1 = Prefs(sp)
        assertEquals(0, sp.editCalls)
        assertTrue(sp.data.isEmpty())

        session1.gesturesEnabled = false
        assertEquals(1, sp.editCalls)
        assertEquals(false, sp.data[Prefs.KEY_GESTURES_ENABLED])
        assertEquals(true, sp.data[LayoutPackPrefsMigration.KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3])
        assertEquals(true, sp.data[LayoutPackPrefsMigration.KEY_DEFAULT_PALETTE_MIGRATED_TO_M3])

        // Subsequent writes skip repeated sentinel checks once markers are cached as persisted
        val containsBeforeSecondWrite = sp.containsCalls
        session1.gesturesEnabled = true
        assertEquals(2, sp.editCalls)
        assertEquals(containsBeforeSecondWrite, sp.containsCalls)

        // Session 2: cold start keeps M3 defaults with zero sp.all scans and zero extra edits
        val session2 = Prefs(sp)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, session2.layoutKey)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, session2.paletteKey)
        assertFalse(sp.contains(LayoutPackPrefsMigration.KEY_LAYOUT))
        assertFalse(sp.contains(LayoutPackPrefsMigration.KEY_PALETTE))
        assertEquals(2, sp.editCalls)
        assertEquals(0, sp.getAllCalls)
    }

    @Test
    fun hasLegacyPrefsPerformsZeroSpAllCallsAndMigratedStoreBypassesSentinelScan() {
        val emptySp = InMemorySharedPreferences()
        assertFalse(LayoutPackPrefsMigration.hasLegacyPrefs(emptySp))
        assertEquals(0, emptySp.getAllCalls)

        val legacySp = InMemorySharedPreferences()
        legacySp.data[Prefs.KEY_GESTURES_ENABLED] = false
        assertTrue(LayoutPackPrefsMigration.hasLegacyPrefs(legacySp))
        assertEquals(0, legacySp.getAllCalls)

        val migratedSp = InMemorySharedPreferences()
        migratedSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_LAYOUT_MIGRATED_TO_M3] = true
        migratedSp.data[LayoutPackPrefsMigration.KEY_DEFAULT_PALETTE_MIGRATED_TO_M3] = true
        migratedSp.data[Prefs.KEY_GESTURES_ENABLED] = false
        migratedSp.containsCalls = 0
        migratedSp.getAllCalls = 0
        migratedSp.editCalls = 0

        val prefs = Prefs(migratedSp)
        assertEquals(0, migratedSp.getAllCalls)
        assertEquals(0, migratedSp.editCalls)
        assertEquals(2, migratedSp.containsCalls)
        assertEquals(Prefs.DEFAULT_LAYOUT_KEY, prefs.layoutKey)
        assertEquals(Prefs.DEFAULT_PALETTE_KEY, prefs.paletteKey)
        assertEquals(0, migratedSp.getAllCalls)
        assertEquals(0, migratedSp.editCalls)
    }

    @Test
    fun secretStoreRemoveWithPrefixSkipsEditWhenEmptyAndRemovesMatches() {
        val sp = InMemorySharedPreferences()
        sp.data["mfa:agni:alice"] = "enc-mfa"
        val store = SecretStore(sp)

        store.removeWithPrefix("pwd:")
        assertEquals(0, sp.editCalls)
        assertEquals(0, sp.applyCalls)
        assertTrue(sp.contains("mfa:agni:alice"))

        sp.data["pwd:agni:alice"] = "enc-pwd-1"
        sp.data["pwd:local:bob"] = "enc-pwd-2"
        store.removeWithPrefix("pwd:")

        assertEquals(1, sp.editCalls)
        assertEquals(1, sp.applyCalls)
        assertFalse(sp.contains("pwd:agni:alice"))
        assertFalse(sp.contains("pwd:local:bob"))
        assertTrue(sp.contains("mfa:agni:alice"))

        store.remove("mfa:agni:alice")
        assertFalse(sp.contains("mfa:agni:alice"))
        assertEquals(2, sp.editCalls)
        assertEquals(2, sp.applyCalls)
    }

    @Test
    fun legacyCustomGridJsonDecodesWithEmptyRecoveryDefaultsAndSanitizesUnsafeUrls() {
        // Legacy serialized JSON from before registerUrl/passwordUrl/helpUrl existed.
        val legacyJson = """
            [
              {
                "key": "custom-legacy-12345678",
                "label": "Legacy Grid",
                "loginUrl": "http://legacy.example.org:8002/",
                "splashUrl": "http://legacy.example.org/welcome",
                "destinationsUrl": "",
                "gridInfoUrl": "http://legacy.example.org:8002/get_grid_info",
                "statusApiUrl": "",
                "termsUrl": ""
              }
            ]
        """.trimIndent()
        val decodedLegacy = Grid.decodeCustomList(legacyJson)
        assertEquals(1, decodedLegacy.size)
        assertEquals("Legacy Grid", decodedLegacy[0].label)
        assertEquals("", decodedLegacy[0].registerUrl)
        assertEquals("", decodedLegacy[0].passwordUrl)
        assertEquals("", decodedLegacy[0].helpUrl)

        // New custom grid with account URLs round-trips cleanly through Prefs.
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)
        val withRecovery = Grid(
            key = LoginClient.customGridKey("https://modern.example.org:8002/", "modern"),
            label = "Modern Grid",
            loginUrl = "https://modern.example.org:8002/",
            registerUrl = "https://modern.example.org/signup",
            passwordUrl = "https://modern.example.org/reset",
            helpUrl = "https://modern.example.org/help",
        )
        prefs.addCustomGrid(withRecovery)
        val reloaded = Prefs(sp).loadCustomGrids()
        assertEquals(listOf(withRecovery), reloaded)

        // Stored JSON with invalid schemes for recovery URLs is stripped on decode.
        val unsafeJson = """
            [
              {
                "key": "custom-unsafe-abcdef01",
                "label": "Unsafe Grid",
                "loginUrl": "https://unsafe.example.org:8002/",
                "termsUrl": "javascript:alert(0)",
                "registerUrl": "javascript:alert(1)",
                "passwordUrl": "file:///etc/passwd",
                "helpUrl": "ftp://unsafe.example.org/help"
              }
            ]
        """.trimIndent()
        val decodedUnsafe = Grid.decodeCustomList(unsafeJson)
        assertEquals(1, decodedUnsafe.size)
        assertEquals("", decodedUnsafe[0].termsUrl)
        assertEquals("", decodedUnsafe[0].registerUrl)
        assertEquals("", decodedUnsafe[0].passwordUrl)
        assertEquals("", decodedUnsafe[0].helpUrl)

        // Remote cleartext HTTP and embedded userInfo URLs are rejected for account/terms/help links,
        // while HTTPS and loopback URLs remain supported.
        val cleartextAndUserInfoJson = """
            [
              {
                "key": "custom-cleartext-11111111",
                "label": "Cleartext Grid",
                "loginUrl": "http://cleartext.example.org:8002/",
                "termsUrl": "http://cleartext.example.org/terms",
                "registerUrl": "http://cleartext.example.org/register",
                "passwordUrl": "http://cleartext.example.org/password",
                "helpUrl": "http://cleartext.example.org/help"
              },
              {
                "key": "custom-userinfo-22222222",
                "label": "UserInfo Grid",
                "loginUrl": "https://userinfo.example.org:8002/",
                "termsUrl": "https://user:pass@userinfo.example.org/terms",
                "registerUrl": "https://user:pass@userinfo.example.org/register",
                "passwordUrl": "http://user:pass@127.0.0.1:9000/password",
                "helpUrl": "https://user@userinfo.example.org/help"
              },
              {
                "key": "custom-loopback-33333333",
                "label": "Loopback Grid",
                "loginUrl": "http://127.0.0.1:9000/",
                "termsUrl": "http://127.0.0.1:9000/terms",
                "registerUrl": "http://localhost:9000/register",
                "passwordUrl": "http://127.0.0.1:9000/password",
                "helpUrl": "https://help.example.org/support"
              }
            ]
        """.trimIndent()
        val decodedPolicy = Grid.decodeCustomList(cleartextAndUserInfoJson)
        assertEquals(3, decodedPolicy.size)

        assertEquals("", decodedPolicy[0].termsUrl)
        assertEquals("", decodedPolicy[0].registerUrl)
        assertEquals("", decodedPolicy[0].passwordUrl)
        assertEquals("", decodedPolicy[0].helpUrl)

        assertEquals("", decodedPolicy[1].termsUrl)
        assertEquals("", decodedPolicy[1].registerUrl)
        assertEquals("", decodedPolicy[1].passwordUrl)
        assertEquals("", decodedPolicy[1].helpUrl)

        assertEquals("http://127.0.0.1:9000/terms", decodedPolicy[2].termsUrl)
        assertEquals("http://localhost:9000/register", decodedPolicy[2].registerUrl)
        assertEquals("http://127.0.0.1:9000/password", decodedPolicy[2].passwordUrl)
        assertEquals("https://help.example.org/support", decodedPolicy[2].helpUrl)
    }

    @Test
    fun secretStoreCachesKeyHandleAcrossCallsAndEvictsOnFailure() {
        val sp = InMemorySharedPreferences()
        val keyLoads = AtomicInteger(0)
        var failNextPutWithBrokenKey = false
        val validKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val brokenKey: SecretKey = SecretKeySpec(byteArrayOf(1, 2, 3), "AES")
        val store = SecretStore(sp, alias = "test_secrets") {
            keyLoads.incrementAndGet()
            if (failNextPutWithBrokenKey) brokenKey else validKey
        }

        store.put("k1", "secret-one")
        store.put("k2", "secret-two")
        assertEquals("secret-one", store.get("k1"))
        assertEquals("secret-two", store.get("k2"))
        assertEquals("SecretKey handle must be cached across repeated put/get calls", 1, keyLoads.get())

        // Corrupt ciphertext forces a decrypt failure, removing the entry and evicting the cached key.
        sp.data["k1"] = "not-valid-base64!!!"
        assertEquals("", store.get("k1"))
        assertFalse(sp.contains("k1"))

        // Next call re-fetches the key handle and recovers cleanly.
        assertEquals("secret-two", store.get("k2"))
        assertEquals("Decrypt failure must evict cached SecretKey so next call re-loads it", 2, keyLoads.get())

        // Trigger a put() failure with an invalid key size and verify eviction + recovery.
        sp.data["k3"] = "not-valid-base64!!!"
        assertEquals("", store.get("k3"))
        failNextPutWithBrokenKey = true
        store.put("k3", "will-fail")
        assertFalse(sp.contains("k3"))
        assertEquals(3, keyLoads.get())

        failNextPutWithBrokenKey = false
        store.put("k3", "recovered-secret")
        assertEquals("recovered-secret", store.get("k3"))
        assertEquals("Encrypt failure must evict cached SecretKey so next put recovers", 4, keyLoads.get())
    }

    @Test
    fun mcpTokenGenerationAndRotationAvoidRedundantDecryptReads() {
        val sp = InMemorySharedPreferences()
        val keyLoads = AtomicInteger(0)
        val validKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(sp, alias = "test_mcp_secrets") {
            keyLoads.incrementAndGet()
            validKey
        }
        val prefs = Prefs(sp = sp, secrets = store)

        // First bearer token generation: 1 miss read + 1 put, no post-put re-read.
        val bearer = prefs.mcpBearerToken
        assertTrue(bearer.length >= 22)
        assertEquals(1, sp.getStringCalls[Prefs.MCP_BEARER_TOKEN] ?: 0)
        assertEquals(1, keyLoads.get())

        // First relay token generation: reads MCP_BEARER_TOKEN once, reads MCP_RELAY_TOKEN once (miss),
        // writes relay token once, and returns generated value directly without re-reading either key.
        val relay = prefs.mcpRelayToken
        assertTrue(relay.length >= 22)
        assertNotEquals(bearer, relay)
        assertEquals(2, sp.getStringCalls[Prefs.MCP_BEARER_TOKEN] ?: 0)
        assertEquals(1, sp.getStringCalls[Prefs.MCP_RELAY_TOKEN] ?: 0)
        assertEquals(1, keyLoads.get())

        // Rotating bearer token writes directly without reading or re-decrypting MCP_BEARER_TOKEN.
        val rotatedBearer = prefs.rotateMcpBearerToken()
        assertTrue(rotatedBearer.length >= 22)
        assertNotEquals(bearer, rotatedBearer)
        assertEquals(2, sp.getStringCalls[Prefs.MCP_BEARER_TOKEN] ?: 0)

        // Rotating relay token reads MCP_BEARER_TOKEN once to ensure distinctness, writes relay token,
        // and does not re-decrypt MCP_RELAY_TOKEN.
        val rotatedRelay = prefs.rotateMcpRelayToken()
        assertTrue(rotatedRelay.length >= 22)
        assertNotEquals(relay, rotatedRelay)
        assertNotEquals(rotatedBearer, rotatedRelay)
        assertEquals(3, sp.getStringCalls[Prefs.MCP_BEARER_TOKEN] ?: 0)
        assertEquals(1, sp.getStringCalls[Prefs.MCP_RELAY_TOKEN] ?: 0)

        // A separate Prefs instance over the same SharedPreferences reads the rotated values directly.
        val separatePrefs = Prefs(sp = sp, secrets = SecretStore(sp, alias = "test_mcp_secrets") { validKey })
        assertEquals(rotatedBearer, separatePrefs.mcpBearerToken)
        assertEquals(rotatedRelay, separatePrefs.mcpRelayToken)
    }

    @Test
    fun addCustomGridDeduplicatesDefaultPortVariantsAndKeepsCrossSchemePortsDistinct() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val httpsPortless = Grid(
            key = LoginClient.customGridKey("https://alpha.example.org/", "alpha"),
            label = "Alpha HTTPS",
            loginUrl = "https://alpha.example.org/",
        )
        val httpsPort443 = Grid(
            key = "custom-alpha-legacy-443",
            label = "Alpha HTTPS 443",
            loginUrl = "https://alpha.example.org:443/",
        )
        val httpPort80 = Grid(
            key = LoginClient.customGridKey("http://beta.example.org:80/", "beta"),
            label = "Beta HTTP 80",
            loginUrl = "http://beta.example.org:80/",
        )
        val httpPort443 = Grid(
            key = LoginClient.customGridKey("http://beta.example.org:443/", "beta"),
            label = "Beta HTTP 443",
            loginUrl = "http://beta.example.org:443/",
        )
        val httpsPort80 = Grid(
            key = LoginClient.customGridKey("https://alpha.example.org:80/", "alpha"),
            label = "Alpha HTTPS 80",
            loginUrl = "https://alpha.example.org:80/",
        )

        val afterFirst = prefs.addCustomGrid(httpsPortless)
        assertEquals(1, afterFirst.size)

        // Adding the :443 variant deduplicates against the portless HTTPS entry and stores the normalized URL.
        val after443 = prefs.addCustomGrid(httpsPort443)
        assertEquals(1, after443.size)
        assertEquals("https://alpha.example.org/", after443[0].loginUrl)
        assertEquals("Alpha HTTPS 443", after443[0].label)

        // Adding http:80, http:443, and https:80 keeps all distinct grids while normalizing http:80.
        val _ = prefs.addCustomGrid(httpPort80)
        val _ = prefs.addCustomGrid(httpPort443)
        val finalGrids = prefs.addCustomGrid(httpsPort80)
        assertEquals(4, finalGrids.size)
        assertEquals(
            setOf(
                "https://alpha.example.org/",
                "http://beta.example.org/",
                "http://beta.example.org:443/",
                "https://alpha.example.org:80/",
            ),
            finalGrids.map { it.loginUrl }.toSet(),
        )

        // Legacy saved custom grid JSON with :443 preserves its stored key while normalizing loginUrl.
        sp.edit().putString(
            "custom_grids",
            """[{"key":"custom-legacy-443","label":"Legacy 443","loginUrl":"https://legacy443.example.org:443/"}]""",
        ).apply()
        val legacyLoaded = prefs.loadCustomGrids()
        assertEquals(1, legacyLoaded.size)
        assertEquals("custom-legacy-443", legacyLoaded[0].key)
        assertEquals("https://legacy443.example.org/", legacyLoaded[0].loginUrl)
    }

    @Test
    fun removeCustomGridPreservesSharedScopePrefsAndAccountsWhenAliasedBySurvivingGrid() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val localScope = app.linkpoint.core.cache.GridCacheKey.fromGrid(Grid.LOCAL)
        prefs.gridKey = Grid.LOCAL.key
        prefs.activeGridCacheKey = localScope

        // Seed shared Grid.LOCAL scope prefs plus legacy "mock"-keyed entries that alias Grid.LOCAL's scope.
        val localContact = Contact(
            id = "00000000-0000-0000-0000-000000000099",
            name = "Local Friend",
            note = "Keep me",
            savedAt = 10L,
            updatedAt = 20L,
        )
        prefs.saveContacts(listOf(localContact), localScope)
        prefs.setTosAccepted(Grid.LOCAL.key, true)
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.LOCAL.key, Grid.LOCAL.label, "Alice Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.LEGACY_MOCK_KEY, "Legacy Mock", "Bob Resident"))

        val legacyMockMfa = AccountKey.mfaCustomPrefix(Grid.LEGACY_MOCK_KEY) + "bob"
        val legacyMockPwd = AccountKey.passwordCustomPrefix(Grid.LEGACY_MOCK_KEY) + "bob"
        val localMfa = AccountKey.mfaStorageKey(Grid.LOCAL.key, "Alice Resident")
        val localPwd = AccountKey.passwordStorageKey(Grid.LOCAL.key, "Alice Resident")
        sp.edit()
            .putString(legacyMockMfa, "enc-mock-mfa")
            .putString(legacyMockPwd, "enc-mock-pwd")
            .putString(localMfa, "enc-local-mfa")
            .putString(localPwd, "enc-local-pwd")
            .putBoolean("tos_accepted_${Grid.LEGACY_MOCK_KEY}", true)
            .apply()

        // Removing the legacy "mock" alias must NOT wipe Grid.LOCAL's shared scope, accounts, or activeGridCacheKey.
        val _ = prefs.removeCustomGrid(Grid.LEGACY_MOCK_KEY)

        assertEquals(localScope, prefs.activeGridCacheKey)
        assertEquals(Grid.LOCAL.key, prefs.gridKey)
        assertEquals(listOf(localContact), prefs.loadContacts(localScope))
        assertTrue(prefs.tosAccepted(Grid.LOCAL.key))
        assertTrue(sp.contains(localMfa))
        assertTrue(sp.contains(localPwd))
        assertEquals(listOf(Grid.LOCAL.key), prefs.loadSavedAccounts().map { it.gridKey })

        // Keys scoped specifically to the removed "mock" key are still cleaned up.
        assertFalse(sp.contains(legacyMockMfa))
        assertFalse(sp.contains(legacyMockPwd))
        assertFalse(sp.contains("tos_accepted_${Grid.LEGACY_MOCK_KEY}"))
    }

    @Test
    fun removeCustomGridPurgesOnlyTargetGridSpendGuardrails() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )
        prefs.addCustomGrid(grid1)
        prefs.addCustomGrid(grid2)

        val grid1AliceScope = prefs.canonicalAccountScope(grid1.key, "Alice Resident")
        val grid1BobScope = prefs.canonicalAccountScope(grid1.key, "Bob Resident")
        val grid2AliceScope = prefs.canonicalAccountScope(grid2.key, "Alice Resident")
        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

        val grid1Config = LindenSpendGuardrailConfig(dailyCapLinden = 250, mode = SpendGuardrailMode.HARD_BLOCK)
        val grid2Config = LindenSpendGuardrailConfig(dailyCapLinden = 500, mode = SpendGuardrailMode.SOFT_WARNING)
        val agniConfig = LindenSpendGuardrailConfig(dailyCapLinden = 1000, mode = SpendGuardrailMode.HARD_BLOCK)

        prefs.saveLindenSpendGuardrails(grid1AliceScope, grid1Config)
        prefs.saveLindenSpendGuardrails(grid1BobScope, grid1Config)
        prefs.saveLindenSpendGuardrails(grid2AliceScope, grid2Config)
        prefs.saveLindenSpendGuardrails(agniAliceScope, agniConfig)

        prefs.removeCustomGrid(grid1.key)

        assertFalse(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$grid1AliceScope"))
        assertFalse(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$grid1BobScope"))
        assertEquals(LindenSpendGuardrailConfig(), prefs.loadLindenSpendGuardrails(grid1AliceScope))
        assertEquals(LindenSpendGuardrailConfig(), prefs.loadLindenSpendGuardrails(grid1BobScope))

        assertTrue(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$grid2AliceScope"))
        assertTrue(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$agniAliceScope"))
        assertEquals(grid2Config, prefs.loadLindenSpendGuardrails(grid2AliceScope))
        assertEquals(agniConfig, prefs.loadLindenSpendGuardrails(agniAliceScope))
    }

    @Test
    fun removeSavedAccountPurgesOnlyTargetAccountSpendGuardrails() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val customGrid = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        prefs.addCustomGrid(customGrid)

        prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident"))
        prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident"))
        prefs.upsertSavedAccount(SavedAccountProfile(customGrid.key, customGrid.label, "Alice Resident"))

        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val agniBobScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")
        val customAliceScope = prefs.canonicalAccountScope(customGrid.key, "Alice Resident")

        val aliceAgniConfig = LindenSpendGuardrailConfig(dailyCapLinden = 300, mode = SpendGuardrailMode.HARD_BLOCK)
        val bobAgniConfig = LindenSpendGuardrailConfig(dailyCapLinden = 600, mode = SpendGuardrailMode.SOFT_WARNING)
        val aliceCustomConfig = LindenSpendGuardrailConfig(dailyCapLinden = 900, mode = SpendGuardrailMode.HARD_BLOCK)

        prefs.saveLindenSpendGuardrails(agniAliceScope, aliceAgniConfig)
        prefs.saveLindenSpendGuardrails(agniBobScope, bobAgniConfig)
        prefs.saveLindenSpendGuardrails(customAliceScope, aliceCustomConfig)

        prefs.removeSavedAccount(Grid.AGNI.key, "Alice Resident")

        assertFalse(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$agniAliceScope"))
        assertEquals(LindenSpendGuardrailConfig(), prefs.loadLindenSpendGuardrails(agniAliceScope))
        assertEquals(bobAgniConfig, prefs.loadLindenSpendGuardrails(agniBobScope))
        assertEquals(aliceCustomConfig, prefs.loadLindenSpendGuardrails(customAliceScope))

        prefs.removeSavedAccount(customGrid.key, "Alice Resident")

        assertFalse(sp.contains("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$customAliceScope"))
        assertEquals(LindenSpendGuardrailConfig(), prefs.loadLindenSpendGuardrails(customAliceScope))
        assertEquals(bobAgniConfig, prefs.loadLindenSpendGuardrails(agniBobScope))
    }

    @Test
    fun removeSavedAccountPurgesCanonicalAndLegacyAoProfileAndAssetBlacklistOnlyForTargetAccount() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val customGrid = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(customGrid)

        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(customGrid.key, customGrid.label, "Alice Resident"))

        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val agniBobScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")
        val customAliceScope = prefs.canonicalAccountScope(customGrid.key, "Alice Resident")

        val agniAliceLegacy = "${Grid.AGNI.key}_Alice Resident"
        val agniBobLegacy = "${Grid.AGNI.key}_Bob Resident"
        val customAliceLegacy = "${customGrid.key}_Alice Resident"

        val aliceAgniAo = AoProfile(
            enabled = true,
            activeSetId = "alice_agni",
            sets = listOf(AoSet(id = "alice_agni", name = "Alice Agni AO")),
        )
        val bobAgniAo = AoProfile(
            enabled = true,
            activeSetId = "bob_agni",
            sets = listOf(AoSet(id = "bob_agni", name = "Bob Agni AO")),
        )
        val aliceCustomAo = AoProfile(
            enabled = true,
            activeSetId = "alice_custom",
            sets = listOf(AoSet(id = "alice_custom", name = "Alice Custom AO")),
        )

        val aliceAgniBlacklist = listOf(
            AssetBlacklistEntry(UUID.randomUUID(), "Agni Alice Spammer", AssetBlacklistType.OBJECT, "Sandbox", 100L),
        )
        val bobAgniBlacklist = listOf(
            AssetBlacklistEntry(UUID.randomUUID(), "Agni Bob Spammer", AssetBlacklistType.AVATAR, "Hub", 200L),
        )
        val aliceCustomBlacklist = listOf(
            AssetBlacklistEntry(UUID.randomUUID(), "Custom Alice Spammer", AssetBlacklistType.SOUND, "Club", 300L),
        )

        // Persist canonical entries via Prefs APIs.
        prefs.saveAoProfile(agniAliceScope, aliceAgniAo)
        prefs.saveAoProfile(agniBobScope, bobAgniAo)
        prefs.saveAoProfile(customAliceScope, aliceCustomAo)
        prefs.saveAssetBlacklist(agniAliceScope, aliceAgniBlacklist)
        prefs.saveAssetBlacklist(agniBobScope, bobAgniBlacklist)
        prefs.saveAssetBlacklist(customAliceScope, aliceCustomBlacklist)

        // Seed legacy keys alongside canonical keys and unrelated non-account-scoped keys.
        val agniAliceCanonicalAoKey = "ao_profile_${ChatLogStore.sanitizeKey(agniAliceScope)}"
        val agniAliceLegacyAoKey = "ao_profile_${ChatLogStore.sanitizeKey(agniAliceLegacy)}"
        val agniBobLegacyAoKey = "ao_profile_${ChatLogStore.sanitizeKey(agniBobLegacy)}"
        val customAliceCanonicalAoKey = "ao_profile_${ChatLogStore.sanitizeKey(customAliceScope)}"
        val customAliceLegacyAoKey = "ao_profile_${ChatLogStore.sanitizeKey(customAliceLegacy)}"

        val agniAliceCanonicalBlKey = "asset_blacklist_v1_${ChatLogStore.sanitizeKey(agniAliceScope)}"
        val agniAliceLegacyBlKey = "asset_blacklist_v1_${ChatLogStore.sanitizeKey(agniAliceLegacy)}"
        val agniBobLegacyBlKey = "asset_blacklist_v1_${ChatLogStore.sanitizeKey(agniBobLegacy)}"
        val customAliceCanonicalBlKey = "asset_blacklist_v1_${ChatLogStore.sanitizeKey(customAliceScope)}"
        val customAliceLegacyBlKey = "asset_blacklist_v1_${ChatLogStore.sanitizeKey(customAliceLegacy)}"

        sp.edit()
            .putString(agniAliceLegacyAoKey, AoCodec.encode(aliceAgniAo))
            .putString(agniBobLegacyAoKey, AoCodec.encode(bobAgniAo))
            .putString(customAliceLegacyAoKey, AoCodec.encode(aliceCustomAo))
            .putString(agniAliceLegacyBlKey, AssetBlacklistCodec.encode(aliceAgniBlacklist))
            .putString(agniBobLegacyBlKey, AssetBlacklistCodec.encode(bobAgniBlacklist))
            .putString(customAliceLegacyBlKey, AssetBlacklistCodec.encode(aliceCustomBlacklist))
            .putString("notify_tone_im", "chime")
            .putFloat("avatar_hover_z_agni", 0.25f)
            .apply()

        val _ = prefs.removeSavedAccount(Grid.AGNI.key, "Alice Resident")

        // Target account's canonical and legacy keys are purged.
        assertFalse(sp.contains(agniAliceCanonicalAoKey))
        assertFalse(sp.contains(agniAliceLegacyAoKey))
        assertFalse(sp.contains(agniAliceCanonicalBlKey))
        assertFalse(sp.contains(agniAliceLegacyBlKey))
        assertEquals(AoProfile(), prefs.loadAoProfile(agniAliceScope, agniAliceLegacy))
        assertTrue(prefs.loadAssetBlacklist(agniAliceScope, agniAliceLegacy).isEmpty())

        // Other resident on same grid and same resident on custom grid remain intact.
        assertTrue(sp.contains(agniBobLegacyAoKey))
        assertTrue(sp.contains(agniBobLegacyBlKey))
        assertTrue(sp.contains(customAliceCanonicalAoKey))
        assertTrue(sp.contains(customAliceLegacyAoKey))
        assertTrue(sp.contains(customAliceCanonicalBlKey))
        assertTrue(sp.contains(customAliceLegacyBlKey))
        assertEquals(bobAgniAo, prefs.loadAoProfile(agniBobScope))
        assertEquals(bobAgniBlacklist, prefs.loadAssetBlacklist(agniBobScope))
        assertEquals(aliceCustomAo, prefs.loadAoProfile(customAliceScope))
        assertEquals(aliceCustomBlacklist, prefs.loadAssetBlacklist(customAliceScope))

        // Non-account-scoped keys remain untouched.
        assertEquals("chime", sp.getString("notify_tone_im", null))
        assertEquals(0.25f, sp.getFloat("avatar_hover_z_agni", 0f))

        // Removing the custom grid account purges its canonical and legacy keys without affecting Bob on Agni.
        val _ = prefs.removeSavedAccount(customGrid.key, "Alice Resident")
        assertFalse(sp.contains(customAliceCanonicalAoKey))
        assertFalse(sp.contains(customAliceLegacyAoKey))
        assertFalse(sp.contains(customAliceCanonicalBlKey))
        assertFalse(sp.contains(customAliceLegacyBlKey))
        assertEquals(AoProfile(), prefs.loadAoProfile(customAliceScope, customAliceLegacy))
        assertTrue(prefs.loadAssetBlacklist(customAliceScope, customAliceLegacy).isEmpty())
        assertEquals(bobAgniAo, prefs.loadAoProfile(agniBobScope))
        assertEquals(bobAgniBlacklist, prefs.loadAssetBlacklist(agniBobScope))
    }

    @Test
    fun removeCustomGridPurgesMultiHudStateAndChatAiOptOutThreadsForTargetGridOnly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)

        val grid1Scope = GridCacheKey.fromGrid(grid1)
        val grid2Scope = GridCacheKey.fromGrid(grid2)
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val localScope = GridCacheKey.fromGrid(Grid.LOCAL)

        val avatar1 = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val avatar2 = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val hudItem1 = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val hudItem2 = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")

        val grid1Avatar1Entries = listOf(PersistedHudEntry(HudStableKey.AttachItem(hudItem1), scaleFactor = 1.4f, offsetX = 0.2f))
        val grid1Avatar2Entries = listOf(PersistedHudEntry(HudStableKey.ObjectUuid(hudItem2), scaleFactor = 0.8f, hidden = true))
        val grid2Entries = listOf(PersistedHudEntry(HudStableKey.AttachItem(hudItem1), scaleFactor = 1.2f, offsetY = -0.1f))
        val agniEntries = listOf(PersistedHudEntry(HudStableKey.AttachItem(hudItem2), scaleFactor = 1.6f))
        val localEntries = listOf(PersistedHudEntry(HudStableKey.ObjectUuid(hudItem1), scaleFactor = 1.1f))

        prefs.saveMultiHudState(avatar1, grid1Avatar1Entries, grid1Scope)
        prefs.saveMultiHudState(avatar2, grid1Avatar2Entries, grid1Scope)
        prefs.saveMultiHudState(avatar1, grid2Entries, grid2Scope)
        prefs.saveMultiHudState(avatar1, agniEntries, agniScope)
        prefs.saveMultiHudState(avatar1, localEntries, localScope)

        val grid1OptOuts = setOf("im_$avatar1", "group_$hudItem1")
        val grid2OptOuts = setOf("im_$avatar2")
        val agniOptOuts = setOf("group_$hudItem2")
        val localOptOuts = setOf("im_$hudItem1")

        prefs.saveChatAiOptOutThreadIds(grid1OptOuts, grid1Scope)
        prefs.saveChatAiOptOutThreadIds(grid2OptOuts, grid2Scope)
        prefs.saveChatAiOptOutThreadIds(agniOptOuts, agniScope)
        prefs.saveChatAiOptOutThreadIds(localOptOuts, localScope)

        val _ = prefs.removeCustomGrid(grid1.key)

        // Deleted custom grid's multi-HUD and Chat AI opt-out keys are purged.
        assertFalse(sp.contains("${Prefs.KEY_MULTI_HUD_STATE_PREFIX}${grid1Scope}_$avatar1"))
        assertFalse(sp.contains("${Prefs.KEY_MULTI_HUD_STATE_PREFIX}${grid1Scope}_$avatar2"))
        assertFalse(sp.contains("${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$grid1Scope"))
        assertTrue(prefs.loadMultiHudState(avatar1, grid1Scope).isEmpty())
        assertTrue(prefs.loadMultiHudState(avatar2, grid1Scope).isEmpty())
        assertTrue(prefs.loadChatAiOptOutThreadIds(grid1Scope).isEmpty())

        // Other custom grid and built-in grids are untouched.
        assertTrue(sp.contains("${Prefs.KEY_MULTI_HUD_STATE_PREFIX}${grid2Scope}_$avatar1"))
        assertTrue(sp.contains("${Prefs.KEY_MULTI_HUD_STATE_PREFIX}${agniScope}_$avatar1"))
        assertTrue(sp.contains("${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$grid2Scope"))
        assertTrue(sp.contains("${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$agniScope"))
        assertEquals(grid2Entries, prefs.loadMultiHudState(avatar1, grid2Scope))
        assertEquals(agniEntries, prefs.loadMultiHudState(avatar1, agniScope))
        assertEquals(grid2OptOuts, prefs.loadChatAiOptOutThreadIds(grid2Scope))
        assertEquals(agniOptOuts, prefs.loadChatAiOptOutThreadIds(agniScope))

        // Re-adding the deleted custom grid starts with clean state.
        val _ = prefs.addCustomGrid(grid1)
        assertTrue(prefs.loadMultiHudState(avatar1, grid1Scope).isEmpty())
        assertTrue(prefs.loadMultiHudState(avatar2, grid1Scope).isEmpty())
        assertTrue(prefs.loadChatAiOptOutThreadIds(grid1Scope).isEmpty())

        // Removing an aliased grid whose canonical scope is still used by Grid.LOCAL preserves Grid.LOCAL's data.
        val _ = prefs.removeCustomGrid(Grid.LEGACY_MOCK_KEY)
        assertEquals(localEntries, prefs.loadMultiHudState(avatar1, localScope))
        assertEquals(localOptOuts, prefs.loadChatAiOptOutThreadIds(localScope))
    }

    @Test
    fun removeSavedAccountPurgesRecentPeopleAndFavoriteLandmarkOrderOnlyForTargetAccount() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val customGrid = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(customGrid)

        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident"))
        val _ = prefs.upsertSavedAccount(SavedAccountProfile(customGrid.key, customGrid.label, "Alice Resident"))

        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val agniBobScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")
        val customAliceScope = prefs.canonicalAccountScope(customGrid.key, "Alice Resident")

        val aliceAgniRecent = listOf(
            RecentPerson(UUID.randomUUID(), "Friend One", RecentInteractionSource.IM, 1_000L),
        )
        val bobAgniRecent = listOf(
            RecentPerson(UUID.randomUUID(), "Friend Two", RecentInteractionSource.NEARBY, 2_000L),
        )
        val aliceCustomRecent = listOf(
            RecentPerson(UUID.randomUUID(), "Craft Friend", RecentInteractionSource.LOCAL_CHAT, 3_000L),
        )

        val aliceAgniOrder = listOf(UUID.randomUUID(), UUID.randomUUID())
        val bobAgniOrder = listOf(UUID.randomUUID())
        val aliceCustomOrder = listOf(UUID.randomUUID(), UUID.randomUUID())

        prefs.saveRecentPeople(agniAliceScope, aliceAgniRecent)
        prefs.saveRecentPeople(agniBobScope, bobAgniRecent)
        prefs.saveRecentPeople(customAliceScope, aliceCustomRecent)

        prefs.saveFavoriteLandmarkOrder(Grid.AGNI.key, "Alice Resident", aliceAgniOrder)
        prefs.saveFavoriteLandmarkOrder(Grid.AGNI.key, "Bob Resident", bobAgniOrder)
        prefs.saveFavoriteLandmarkOrder(customGrid.key, "Alice Resident", aliceCustomOrder)

        val agniAliceRecentKey = "${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceScope)}"
        val agniBobRecentKey = "${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}${ChatLogStore.sanitizeKey(agniBobScope)}"
        val customAliceRecentKey = "${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}${ChatLogStore.sanitizeKey(customAliceScope)}"

        val agniAliceFavOrderKey = "${Prefs.KEY_FAVORITES_ORDER_V1_PREFIX}$agniAliceScope"
        val agniBobFavOrderKey = "${Prefs.KEY_FAVORITES_ORDER_V1_PREFIX}$agniBobScope"
        val customAliceFavOrderKey = "${Prefs.KEY_FAVORITES_ORDER_V1_PREFIX}$customAliceScope"

        // Removing Alice on Agni purges only Alice on Agni.
        val _ = prefs.removeSavedAccount(Grid.AGNI.key, "Alice Resident")

        assertFalse(sp.contains(agniAliceRecentKey))
        assertFalse(sp.contains(agniAliceFavOrderKey))
        assertTrue(prefs.loadRecentPeople(agniAliceScope).isEmpty())
        assertTrue(prefs.loadFavoriteLandmarkOrder(Grid.AGNI.key, "Alice Resident").isEmpty())

        assertTrue(sp.contains(agniBobRecentKey))
        assertTrue(sp.contains(agniBobFavOrderKey))
        assertTrue(sp.contains(customAliceRecentKey))
        assertTrue(sp.contains(customAliceFavOrderKey))
        assertEquals(bobAgniRecent, prefs.loadRecentPeople(agniBobScope))
        assertEquals(bobAgniOrder, prefs.loadFavoriteLandmarkOrder(Grid.AGNI.key, "Bob Resident"))
        assertEquals(aliceCustomRecent, prefs.loadRecentPeople(customAliceScope))
        assertEquals(aliceCustomOrder, prefs.loadFavoriteLandmarkOrder(customGrid.key, "Alice Resident"))

        // Removing Alice on custom grid purges only Alice on custom grid without touching Bob on Agni.
        val _ = prefs.removeSavedAccount(customGrid.key, "Alice Resident")

        assertFalse(sp.contains(customAliceRecentKey))
        assertFalse(sp.contains(customAliceFavOrderKey))
        assertTrue(prefs.loadRecentPeople(customAliceScope).isEmpty())
        assertTrue(prefs.loadFavoriteLandmarkOrder(customGrid.key, "Alice Resident").isEmpty())

        assertTrue(sp.contains(agniBobRecentKey))
        assertTrue(sp.contains(agniBobFavOrderKey))
        assertEquals(bobAgniRecent, prefs.loadRecentPeople(agniBobScope))
        assertEquals(bobAgniOrder, prefs.loadFavoriteLandmarkOrder(Grid.AGNI.key, "Bob Resident"))
    }

    @Test
    fun removeCustomGridPurgesVipFriendsAndProtectedFoldersForTargetGridOnly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)

        val grid1AliceScope = prefs.canonicalAccountScope(grid1.key, "Alice Resident")
        val grid1BobScope = prefs.canonicalAccountScope(grid1.key, "Bob Resident")
        val grid2AliceScope = prefs.canonicalAccountScope(grid2.key, "Alice Resident")
        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val localAliceScope = prefs.canonicalAccountScope(Grid.LOCAL.key, "Alice Resident")

        val vip1 = setOf(UUID.fromString("11111111-1111-4111-8111-111111111111"))
        val vip2 = setOf(UUID.fromString("22222222-2222-4222-8222-222222222222"))
        val vip3 = setOf(UUID.fromString("33333333-3333-4333-8333-333333333333"))
        val folder1 = setOf(UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"))
        val folder2 = setOf(UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"))
        val folder3 = setOf(UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc"))

        prefs.saveVipFriendIds(grid1AliceScope, vip1)
        prefs.saveVipFriendIds(grid1BobScope, vip2)
        prefs.saveVipFriendIds(grid2AliceScope, vip2)
        prefs.saveVipFriendIds(agniAliceScope, vip3)
        prefs.saveVipFriendIds(localAliceScope, vip1)

        prefs.saveProtectedFolderIds(grid1AliceScope, folder1)
        prefs.saveProtectedFolderIds(grid1BobScope, folder2)
        prefs.saveProtectedFolderIds(grid2AliceScope, folder2)
        prefs.saveProtectedFolderIds(agniAliceScope, folder3)
        prefs.saveProtectedFolderIds(localAliceScope, folder1)

        val _ = prefs.removeCustomGrid(grid1.key)

        // Deleted custom grid keys are purged.
        assertFalse(sp.contains("${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1AliceScope)}"))
        assertFalse(sp.contains("${Prefs.KEY_VIP_FRIENDS_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1BobScope)}"))
        assertFalse(sp.contains("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1AliceScope)}"))
        assertFalse(sp.contains("${Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1BobScope)}"))
        assertTrue(prefs.loadVipFriendIds(grid1AliceScope).isEmpty())
        assertTrue(prefs.loadVipFriendIds(grid1BobScope).isEmpty())
        assertTrue(prefs.loadProtectedFolderIds(grid1AliceScope).isEmpty())
        assertTrue(prefs.loadProtectedFolderIds(grid1BobScope).isEmpty())

        // Other custom grid and built-in grids remain intact.
        assertEquals(vip2, prefs.loadVipFriendIds(grid2AliceScope))
        assertEquals(vip3, prefs.loadVipFriendIds(agniAliceScope))
        assertEquals(folder2, prefs.loadProtectedFolderIds(grid2AliceScope))
        assertEquals(folder3, prefs.loadProtectedFolderIds(agniAliceScope))

        // Removing an aliased grid whose canonical scope is still used by Grid.LOCAL preserves Grid.LOCAL's keys.
        val _ = prefs.removeCustomGrid(Grid.LEGACY_MOCK_KEY)
        assertEquals(vip1, prefs.loadVipFriendIds(localAliceScope))
        assertEquals(folder1, prefs.loadProtectedFolderIds(localAliceScope))
    }

    @Test
    fun updateCustomGridPreservesKeyOrderAccountsCredentialsAndTransportFlags() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = "custom-alpha",
            label = "Alpha Grid",
            loginUrl = "https://alpha.example.test:8002/",
            splashUrl = "https://alpha.example.test/old-welcome",
            allowCleartextCaps = false,
            allowInsecureTls = false,
        )
        val grid2 = Grid(
            key = "custom-beta",
            label = "Beta Grid",
            loginUrl = "https://beta.example.test:8002/",
        )
        val grid3 = Grid(
            key = "custom-gamma",
            label = "Gamma Grid",
            loginUrl = "https://gamma.example.test:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)
        val _ = prefs.addCustomGrid(grid3)

        val account = SavedAccountProfile(
            gridKey = grid2.key,
            gridLabel = grid2.label,
            residentName = "Wolf Resident",
        )
        val _ = prefs.upsertSavedAccount(account)
        val pwdKey = AccountKey.passwordStorageKey(grid2.key, account.residentName)
        val mfaKey = AccountKey.mfaStorageKey(grid2.key, account.residentName)
        sp.edit()
            .putString(pwdKey, "encrypted-pwd")
            .putString(mfaKey, "encrypted-mfa")
            .apply()
        prefs.setTosAccepted(grid2.key, true)

        val edited = grid2.copy(
            key = "completely-different-key",
            label = "Beta Grid Renamed",
            loginUrl = "http://beta.example.test:9000/",
            splashUrl = "https://beta.example.test/welcome",
            destinationsUrl = "https://beta.example.test/destinations",
            registerUrl = "https://beta.example.test/register",
            passwordUrl = "https://beta.example.test/password",
            helpUrl = "https://beta.example.test/help",
            allowCleartextCaps = true,
            allowInsecureTls = true,
        )
        val updatedList = prefs.updateCustomGrid(grid2.key, edited)

        assertEquals(listOf("custom-alpha", "custom-beta", "custom-gamma"), updatedList.map { it.key })
        val persisted = updatedList[1]
        assertEquals(grid2.key, persisted.key)
        assertEquals("Beta Grid Renamed", persisted.label)
        assertEquals("http://beta.example.test:9000/", persisted.loginUrl)
        assertEquals("https://beta.example.test/welcome", persisted.splashUrl)
        assertEquals("https://beta.example.test/destinations", persisted.destinationsUrl)
        assertEquals("https://beta.example.test/register", persisted.registerUrl)
        assertEquals("https://beta.example.test/password", persisted.passwordUrl)
        assertEquals("https://beta.example.test/help", persisted.helpUrl)
        assertTrue(persisted.allowCleartextCaps)
        assertTrue(persisted.allowInsecureTls)

        // Saved accounts, credentials, MFA tokens, and ToS acceptance stay intact.
        assertEquals(listOf(account), prefs.loadSavedAccounts())
        assertEquals("encrypted-pwd", sp.getString(pwdKey, null))
        assertEquals("encrypted-mfa", sp.getString(mfaKey, null))
        assertTrue(prefs.tosAccepted(grid2.key))
    }

    @Test
    fun updateCustomGridRejectsDuplicateUrisOnOtherGridsAndPresetKeys() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = "custom-one",
            label = "Grid One",
            loginUrl = "https://one.example.test:8002/",
        )
        val grid2 = Grid(
            key = "custom-two",
            label = "Grid Two",
            loginUrl = "https://two.example.test:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)

        val duplicateErr = runCatching {
            prefs.updateCustomGrid(grid2.key, grid2.copy(loginUrl = "https://one.example.test:8002/"))
        }.exceptionOrNull()
        assertTrue(duplicateErr is IllegalArgumentException)
        assertEquals(listOf(grid1, grid2), prefs.loadCustomGrids())

        val presetAgniErr = runCatching {
            prefs.updateCustomGrid(Grid.AGNI.key, Grid.AGNI.copy(label = "Tampered"))
        }.exceptionOrNull()
        assertTrue(presetAgniErr is IllegalArgumentException)

        val presetAditiErr = runCatching {
            prefs.updateCustomGrid(Grid.ADITI.key, Grid.ADITI.copy(label = "Tampered"))
        }.exceptionOrNull()
        assertTrue(presetAditiErr is IllegalArgumentException)

        val missingErr = runCatching {
            prefs.updateCustomGrid("custom-nonexistent", grid1)
        }.exceptionOrNull()
        assertTrue(missingErr is IllegalArgumentException)
    }

    @Test
    fun removeCustomGridPurgesCanonicalAndLegacyMediaFilterKeysForTargetGridOnly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val grid2 = Grid(
            key = LoginClient.customGridKey("http://metro.example.org:8002/", "metro"),
            label = "Metropolis",
            loginUrl = "http://metro.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)

        val grid1AliceScope = prefs.canonicalAccountScope(grid1.key, "Alice Resident")
        val grid1AliceLegacy = "${grid1.key}_Alice Resident"
        val grid1BobScope = prefs.canonicalAccountScope(grid1.key, "Bob Resident")
        val grid2AliceScope = prefs.canonicalAccountScope(grid2.key, "Alice Resident")
        val grid2AliceLegacy = "${grid2.key}_Alice Resident"
        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

        val grid1AliceRules = MediaFilterRules(
            allowedDomains = listOf("stream.somafm.com"),
            blockedDomains = listOf("ads.craft.example.org"),
        )
        val grid1BobRules = MediaFilterRules(allowedDomains = listOf("bob.example.org"))
        val grid2AliceRules = MediaFilterRules(allowedDomains = listOf("metro.example.org"))
        val agniAliceRules = MediaFilterRules(blockedDomains = listOf("blocked.agni.example.org"))

        prefs.saveMediaFilterRules(grid1AliceScope, grid1AliceRules)
        prefs.saveMediaFilterRules(grid1BobScope, grid1BobRules)
        prefs.saveMediaFilterRules(grid2AliceScope, grid2AliceRules)
        prefs.saveMediaFilterRules(agniAliceScope, agniAliceRules)

        val grid1AliceCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1AliceScope)}"
        val grid1AliceLegacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1AliceLegacy)}"
        val grid1BobCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(grid1BobScope)}"
        val grid2AliceCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(grid2AliceScope)}"
        val grid2AliceLegacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(grid2AliceLegacy)}"
        val agniAliceCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceScope)}"

        sp.edit()
            .putString(grid1AliceLegacyKey, MediaFilterRulesCodec.encode(grid1AliceRules))
            .putString(grid2AliceLegacyKey, MediaFilterRulesCodec.encode(grid2AliceRules))
            .apply()

        val _ = prefs.removeCustomGrid(grid1.key)

        // Deleted custom grid canonical and legacy keys are purged.
        assertFalse(sp.contains(grid1AliceCanonicalKey))
        assertFalse(sp.contains(grid1AliceLegacyKey))
        assertFalse(sp.contains(grid1BobCanonicalKey))
        assertEquals(MediaFilterRules.EMPTY, prefs.loadMediaFilterRules(grid1AliceScope, grid1AliceLegacy))
        assertEquals(MediaFilterRules.EMPTY, prefs.loadMediaFilterRules(grid1BobScope))

        // Other custom grid and built-in grid keys remain intact.
        assertTrue(sp.contains(grid2AliceCanonicalKey))
        assertTrue(sp.contains(grid2AliceLegacyKey))
        assertTrue(sp.contains(agniAliceCanonicalKey))
        assertEquals(grid2AliceRules, prefs.loadMediaFilterRules(grid2AliceScope))
        assertEquals(agniAliceRules, prefs.loadMediaFilterRules(agniAliceScope))
    }

    @Test
    fun removeSavedAccountPurgesCanonicalAndLegacyMediaFilterKeysForTargetAccountOnly() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val customGrid = Grid(
            key = LoginClient.customGridKey("http://craft.example.org:8002/", "craft"),
            label = "Craft World",
            loginUrl = "http://craft.example.org:8002/",
        )
        val _ = prefs.addCustomGrid(customGrid)

        val agniAliceScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val agniAliceLegacy = "${Grid.AGNI.key}_Alice Resident"
        val agniBobScope = prefs.canonicalAccountScope(Grid.AGNI.key, "Bob Resident")
        val agniBobLegacy = "${Grid.AGNI.key}_Bob Resident"
        val customAliceScope = prefs.canonicalAccountScope(customGrid.key, "Alice Resident")
        val customAliceLegacy = "${customGrid.key}_Alice Resident"

        val aliceAgniRules = MediaFilterRules(
            allowedDomains = listOf("stream.somafm.com"),
            blockedDomains = listOf("ads.example.net"),
        )
        val bobAgniRules = MediaFilterRules(allowedDomains = listOf("bob.example.org"))
        val aliceCustomRules = MediaFilterRules(blockedDomains = listOf("custom.example.net"))

        prefs.saveMediaFilterRules(agniAliceScope, aliceAgniRules)
        prefs.saveMediaFilterRules(agniBobScope, bobAgniRules)
        prefs.saveMediaFilterRules(customAliceScope, aliceCustomRules)

        val agniAliceCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceScope)}"
        val agniAliceLegacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(agniAliceLegacy)}"
        val agniBobLegacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(agniBobLegacy)}"
        val customAliceCanonicalKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(customAliceScope)}"
        val customAliceLegacyKey = "${Prefs.KEY_MEDIA_FILTER_V1_PREFIX}${ChatLogStore.sanitizeKey(customAliceLegacy)}"

        sp.edit()
            .putString(agniAliceLegacyKey, MediaFilterRulesCodec.encode(aliceAgniRules))
            .putString(agniBobLegacyKey, MediaFilterRulesCodec.encode(bobAgniRules))
            .putString(customAliceLegacyKey, MediaFilterRulesCodec.encode(aliceCustomRules))
            .apply()

        val _ = prefs.removeSavedAccount(Grid.AGNI.key, "Alice Resident")

        // Removed account canonical and legacy keys are purged.
        assertFalse(sp.contains(agniAliceCanonicalKey))
        assertFalse(sp.contains(agniAliceLegacyKey))
        assertEquals(MediaFilterRules.EMPTY, prefs.loadMediaFilterRules(agniAliceScope, agniAliceLegacy))

        // Other resident on same grid and same resident on custom grid remain intact.
        assertTrue(sp.contains(agniBobLegacyKey))
        assertTrue(sp.contains(customAliceCanonicalKey))
        assertTrue(sp.contains(customAliceLegacyKey))
        assertEquals(bobAgniRules, prefs.loadMediaFilterRules(agniBobScope))
        assertEquals(aliceCustomRules, prefs.loadMediaFilterRules(customAliceScope))

        // Removing the custom grid account purges its canonical and legacy keys without affecting Bob on Agni.
        val _ = prefs.removeSavedAccount(customGrid.key, "Alice Resident")
        assertFalse(sp.contains(customAliceCanonicalKey))
        assertFalse(sp.contains(customAliceLegacyKey))
        assertEquals(MediaFilterRules.EMPTY, prefs.loadMediaFilterRules(customAliceScope, customAliceLegacy))
        assertEquals(bobAgniRules, prefs.loadMediaFilterRules(agniBobScope))
    }

    @Test
    fun updateCustomGridPurgesOldGridCacheKeyPrefsWhilePreservingCredentialsAndSharedScopes() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val grid1 = Grid(
            key = "custom-migrate",
            label = "Migrate Grid",
            loginUrl = "https://old.migrate.example.test:8002/",
        )
        val grid2 = Grid(
            key = "custom-other",
            label = "Other Grid",
            loginUrl = "https://other.example.test:8002/",
        )
        val _ = prefs.addCustomGrid(grid1)
        val _ = prefs.addCustomGrid(grid2)

        val oldScope = GridCacheKey.fromGrid(grid1)
        val otherScope = GridCacheKey.fromGrid(grid2)
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)

        val account = SavedAccountProfile(
            gridKey = grid1.key,
            gridLabel = grid1.label,
            residentName = "Alice Migrate",
        )
        val _ = prefs.upsertSavedAccount(account)
        val pwdKey = AccountKey.passwordStorageKey(grid1.key, account.residentName)
        val mfaKey = AccountKey.mfaStorageKey(grid1.key, account.residentName)
        sp.edit()
            .putString(pwdKey, "encrypted-pwd")
            .putString(mfaKey, "encrypted-mfa")
            .apply()
        prefs.setTosAccepted(grid1.key, true)

        val oldAccountScope = prefs.canonicalAccountScope(grid1.key, account.residentName)
        val otherAccountScope = prefs.canonicalAccountScope(grid2.key, account.residentName)
        val agniAccountScope = prefs.canonicalAccountScope(Grid.AGNI.key, account.residentName)

        // Seed grid-scoped and account-scoped prefs under oldScope, otherScope, and agniScope.
        val agentId = UUID.randomUUID()
        val oldRecentTeleportsKey = "recent_teleports_$oldScope"
        val oldMuteRawKey = "mute_raw_${oldScope}_$agentId"
        val oldCachedFavoritesKey = "cached_favorites_${oldScope}_$agentId"
        val otherRecentTeleportsKey = "recent_teleports_$otherScope"
        val agniRecentTeleportsKey = "recent_teleports_$agniScope"
        sp.edit()
            .putString(oldRecentTeleportsKey, "OldRegion")
            .putString(oldMuteRawKey, "old-mutes")
            .putString(oldCachedFavoritesKey, "old-favorites")
            .putString(otherRecentTeleportsKey, "OtherRegion")
            .putString(agniRecentTeleportsKey, "AgniRegion")
            .apply()

        val oldMediaRules = MediaFilterRules(allowedDomains = listOf("old.stream.example"))
        val otherMediaRules = MediaFilterRules(allowedDomains = listOf("other.stream.example"))
        val agniMediaRules = MediaFilterRules(allowedDomains = listOf("agni.stream.example"))
        prefs.saveMediaFilterRules(oldAccountScope, oldMediaRules)
        prefs.saveMediaFilterRules(otherAccountScope, otherMediaRules)
        prefs.saveMediaFilterRules(agniAccountScope, agniMediaRules)

        val vipId = UUID.randomUUID()
        prefs.saveVipFriendIds(oldAccountScope, setOf(vipId))
        prefs.saveVipFriendIds(otherAccountScope, setOf(vipId))
        prefs.saveVipFriendIds(agniAccountScope, setOf(vipId))

        // 1. Same-URL edit preserves oldScope preferences.
        val _ = prefs.updateCustomGrid(grid1.key, grid1.copy(label = "Migrate Grid Renamed"))
        assertEquals("OldRegion", sp.getString(oldRecentTeleportsKey, null))
        assertEquals(oldMediaRules, prefs.loadMediaFilterRules(oldAccountScope))
        assertEquals(setOf(vipId), prefs.loadVipFriendIds(oldAccountScope))

        // 2. URL change purges oldScope grid-scoped and account-scoped prefs while keeping credentials & other grids.
        val updated = prefs.updateCustomGrid(
            grid1.key,
            grid1.copy(
                label = "Migrate Grid v2",
                loginUrl = "https://new.migrate.example.test:9000/",
            ),
        )
        val newScope = GridCacheKey.fromGrid(updated.first { it.key == grid1.key })
        assertTrue(oldScope != newScope)

        assertFalse(sp.contains(oldRecentTeleportsKey))
        assertFalse(sp.contains(oldMuteRawKey))
        assertFalse(sp.contains(oldCachedFavoritesKey))
        assertEquals(MediaFilterRules.EMPTY, prefs.loadMediaFilterRules(oldAccountScope))
        assertTrue(prefs.loadVipFriendIds(oldAccountScope).isEmpty())

        // Credentials, MFA tokens, ToS flags, and saved accounts remain intact under existingGrid.key.
        assertEquals(listOf(account), prefs.loadSavedAccounts())
        assertEquals("encrypted-pwd", sp.getString(pwdKey, null))
        assertEquals("encrypted-mfa", sp.getString(mfaKey, null))
        assertTrue(prefs.tosAccepted(grid1.key))

        // Unrelated custom grid and preset grid preferences remain intact.
        assertEquals("OtherRegion", sp.getString(otherRecentTeleportsKey, null))
        assertEquals("AgniRegion", sp.getString(agniRecentTeleportsKey, null))
        assertEquals(otherMediaRules, prefs.loadMediaFilterRules(otherAccountScope))
        assertEquals(agniMediaRules, prefs.loadMediaFilterRules(agniAccountScope))
        assertEquals(setOf(vipId), prefs.loadVipFriendIds(otherAccountScope))
        assertEquals(setOf(vipId), prefs.loadVipFriendIds(agniAccountScope))

        // 3. Editing an alias grid whose oldScope is shared with Grid.LOCAL preserves Grid.LOCAL's prefs.
        val localAlias = Grid(
            key = "custom-local-alias",
            label = "Local Alias",
            loginUrl = Grid.LOCAL.loginUrl,
            allowCleartextCaps = true,
        )
        val _ = prefs.addCustomGrid(localAlias)
        val localScope = GridCacheKey.fromGrid(Grid.LOCAL)
        assertEquals(localScope, GridCacheKey.fromGrid(localAlias))
        val localRecentTeleportsKey = "recent_teleports_$localScope"
        val localAccountScope = prefs.canonicalAccountScope(Grid.LOCAL.key, account.residentName)
        sp.edit().putString(localRecentTeleportsKey, "LocalRegion").apply()
        prefs.saveVipFriendIds(localAccountScope, setOf(vipId))

        val _ = prefs.updateCustomGrid(
            localAlias.key,
            localAlias.copy(loginUrl = "https://moved-alias.example.test:8002/"),
        )
        assertEquals("LocalRegion", sp.getString(localRecentTeleportsKey, null))
        assertEquals(setOf(vipId), prefs.loadVipFriendIds(localAccountScope))
    }

    @Test
    fun ambiguousUnrecoverableAliasFailurePreservesStillValidPrefsCredentials() {
        val sp = InMemorySharedPreferences()
        val backend = FakeKeyStoreKeyBackend()
        val alias = "linkpoint_secrets"
        val initialPrefs = Prefs(sp = sp, secrets = SecretStore(sp, alias = alias, keyBackend = backend))
        initialPrefs.savePassword(Grid.AGNI.key, "Alice Resident", "fixture-password")
        initialPrefs.saveMfaHash(Grid.AGNI.key, "Alice Resident", "fixture-mfa-hash")
        val accessCode = initialPrefs.localGridAccessCode
        val baseline = sp.all.toMap()

        // A generic UnrecoverableKeyException need not mean permanent invalidation.
        backend.loadFailure = { UnrecoverableKeyException("Temporary provider state") }
        val during = Prefs(sp = sp, secrets = SecretStore(sp, alias = alias, keyBackend = backend))
        assertEquals("", during.savedPassword(Grid.AGNI.key, "Alice Resident"))
        during.savePassword(Grid.AGNI.key, "Alice Resident", "replacement")
        assertEquals(baseline, sp.all)
        assertTrue(backend.deletedAliases.isEmpty())

        backend.loadFailure = null
        val recovered = Prefs(sp = sp, secrets = SecretStore(sp, alias = alias, keyBackend = backend))
        assertEquals("fixture-password", recovered.savedPassword(Grid.AGNI.key, "Alice Resident"))
        assertEquals("fixture-mfa-hash", recovered.mfaHash(Grid.AGNI.key, "Alice Resident"))
        assertEquals(accessCode, recovered.localGridAccessCode)
        assertEquals(1, backend.generateCalls.get())
    }

    @Test
    fun genericCipherInitErrorsNeverDeleteAliasOrOverwriteExistingCredentials() {
        val sp = InMemorySharedPreferences()
        val backend = FakeKeyStoreKeyBackend()
        val alias = "linkpoint_secrets"
        val valid = FakeKeyStoreKeyBackend.newAes256Key()
        backend.setKey(alias, valid)
        SecretStore(sp, alias = alias, keyBackend = backend).put("saved", "original")
        val baseline = sp.all.toMap()

        for (broken in listOf(
            FakeKeyStoreKeyBackend.invalidLengthAesKey(),
            FakeKeyStoreKeyBackend.providerExceptionOnInitKey(),
        )) {
            backend.setKey(alias, broken)
            val store = SecretStore(sp, alias = alias, keyBackend = backend)
            assertEquals("", store.get("saved"))
            store.put("saved", "replacement")
            assertEquals(baseline, sp.all)
            assertTrue(backend.deletedAliases.isEmpty())
            assertEquals(0, backend.generateCalls.get())
        }
        backend.setKey(alias, valid)
        assertEquals("original", SecretStore(sp, alias = alias, keyBackend = backend).get("saved"))
    }

    @Test
    fun secretStoreSingleEntryCiphertextCorruptionDoesNotDeleteHealthyAlias() {
        val sp = InMemorySharedPreferences()
        val backend = FakeKeyStoreKeyBackend()
        val alias = "linkpoint_secrets"
        val store = SecretStore(sp, alias = alias, keyBackend = backend)

        store.put("healthy", "still-readable")
        store.put("bad_base64", "will-be-corrupted")
        store.put("tampered_gcm", "will-be-tampered")

        // 1. Corrupt Base64 entry.
        sp.data["bad_base64"] = "!!!not-valid-base64!!!"
        assertEquals("", store.get("bad_base64"))
        assertFalse(sp.contains("bad_base64"))

        // 2. Tamper with GCM ciphertext tag bytes (triggers AEADBadTagException).
        val encoded = sp.data["tampered_gcm"] as String
        val raw = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded)
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        sp.data["tampered_gcm"] = Base64.Default.encode(raw)
        assertEquals("", store.get("tampered_gcm"))
        assertTrue(sp.contains("tampered_gcm"))

        // Healthy alias must never be deleted and sibling secrets remain intact.
        assertTrue(backend.deletedAliases.isEmpty())
        assertEquals(1, backend.generateCalls.get())
        assertEquals("still-readable", store.get("healthy"))
    }

    @Test
    fun secretStoreFailsClosedWithoutPlaintextWhenHardwareUnavailableOrRetryExhausted() {
        val sp = InMemorySharedPreferences()
        val alias = "linkpoint_secrets"

        // Case 1: KeyStoreException (hardware unavailable) fails closed without deleting alias or writing plaintext.
        val unavailableBackend = FakeKeyStoreKeyBackend().apply {
            loadFailure = { KeyStoreException("AndroidKeyStore hardware unavailable") }
        }
        val unavailableStore = SecretStore(sp, alias = alias, keyBackend = unavailableBackend)
        unavailableStore.put("secret", "must-not-be-plaintext")
        assertFalse(sp.contains("secret"))
        assertTrue(unavailableBackend.deletedAliases.isEmpty())

        // Case 2: Generic invalid key is ambiguous; no deletion or generation is attempted.
        val permanentlyBrokenBackend = FakeKeyStoreKeyBackend().apply {
            setKey(alias, FakeKeyStoreKeyBackend.invalidLengthAesKey())
            generatedKeyFactory = { FakeKeyStoreKeyBackend.invalidLengthAesKey() }
        }
        val brokenStore = SecretStore(sp, alias = alias, keyBackend = permanentlyBrokenBackend)
        brokenStore.put("secret", "must-not-recurse")
        assertFalse(sp.contains("secret"))
        assertTrue(permanentlyBrokenBackend.deletedAliases.isEmpty())
        assertEquals(0, permanentlyBrokenBackend.generateCalls.get())

        // Verify failure classification contract directly.
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(UnrecoverableKeyException("gone"), isKeyInitialization = true))
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(InvalidKeyException("bad"), isKeyInitialization = true))
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(ProviderException("init"), isKeyInitialization = true))
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(ProviderException("doFinal"), isKeyInitialization = false))
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(AEADBadTagException("tag"), isKeyInitialization = false))
        assertFalse(AndroidKeyStoreKeyManager.isPermanentKeyFailure(KeyStoreException("hw"), isKeyInitialization = true))
    }

    @Test
    fun removeAliasCustomGridClearsExclusiveAccountPrefsAndPreservesSharedCanonicalScope() {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)

        val aliasGrid = Grid(
            key = "custom-agni-alias",
            label = "Second Life Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        val _ = prefs.addCustomGrid(aliasGrid)

        // Exclusive alias account (no surviving Agni account with the same resident name).
        val _ = prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = aliasGrid.key,
                gridLabel = aliasGrid.label,
                residentName = "AliasOnly Resident",
            ),
        )
        // Shared canonical account (exists on both aliasGrid and Grid.AGNI).
        val _ = prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = aliasGrid.key,
                gridLabel = aliasGrid.label,
                residentName = "Shared Resident",
            ),
        )
        val _ = prefs.upsertSavedAccount(
            SavedAccountProfile(
                gridKey = Grid.AGNI.key,
                gridLabel = Grid.AGNI.label,
                residentName = "Shared Resident",
            ),
        )

        val exclusiveScope = prefs.canonicalAccountScope(aliasGrid.key, "AliasOnly Resident")
        val sharedScope = prefs.canonicalAccountScope(aliasGrid.key, "Shared Resident")
        assertEquals(
            prefs.canonicalAccountScope(Grid.AGNI.key, "Shared Resident"),
            sharedScope,
        )

        val recentEntry = listOf(
            RecentPerson(
                id = UUID.fromString("00000000-0000-0000-0000-000000000101"),
                name = "Nearby Friend",
                lastSeenAtMs = 1_700_000_000_000L,
                source = RecentInteractionSource.IM,
            ),
        )
        prefs.saveRecentPeople(exclusiveScope, recentEntry)
        prefs.saveRecentPeople(sharedScope, recentEntry)
        val vipId = UUID.fromString("00000000-0000-0000-0000-000000000202")
        prefs.saveVipFriendIds(exclusiveScope, setOf(vipId))
        prefs.saveVipFriendIds(sharedScope, setOf(vipId))

        val _ = prefs.removeCustomGrid(aliasGrid.key)

        assertTrue(
            "Exclusive alias recent_people_v1_ pref must be cleared on alias grid deletion",
            prefs.loadRecentPeople(exclusiveScope).isEmpty(),
        )
        assertTrue(
            "Exclusive alias VIP friends pref must be cleared on alias grid deletion",
            prefs.loadVipFriendIds(exclusiveScope).isEmpty(),
        )
        assertEquals(
            "Surviving shared canonical account recent_people_v1_ pref must be preserved",
            recentEntry,
            prefs.loadRecentPeople(sharedScope),
        )
        assertEquals(
            "Surviving shared canonical account VIP friends pref must be preserved",
            setOf(vipId),
            prefs.loadVipFriendIds(sharedScope),
        )
        assertEquals(
            listOf(SavedAccountProfile.normalizedIdentity(Grid.AGNI.key, "Shared Resident")),
            prefs.loadSavedAccounts().map { it.normalizedIdentity() },
        )
    }
}
