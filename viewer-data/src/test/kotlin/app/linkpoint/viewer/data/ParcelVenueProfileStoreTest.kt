package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ParcelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

private class VenueTestSharedPreferences : SharedPreferences {
    val data = LinkedHashMap<String, Any?>()

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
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
            if (clearAll) data.clear()
            removals.forEach { data.remove(it) }
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class ParcelVenueProfileStoreTest {

    private fun testParcel(
        localId: Int = 12,
        name: String = "Neon Pulse Club",
        parcelId: UUID? = null,
    ): ParcelInfo = ParcelInfo(
        localId = localId,
        name = name,
        description = "",
        areaSqm = 4096,
        ownerId = null,
        maxPrims = 1000,
        totalPrims = 400,
        musicUrl = "https://stream.example.com/club",
        mediaUrl = "",
        parcelId = parcelId,
    )

    @Test
    fun matchesByParcelUuidFirstAndFallsBackToRegionHandleAndLocalId() {
        val sp = VenueTestSharedPreferences()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val store = ParcelVenueProfileStore(prefs)
        val clubUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val homeRegionHandle = 1_099_511_627_776L

        val clubProfile = ParcelVenueProfile(
            key = ParcelVenueKey.fromParcel(
                gridScope = "second_life",
                regionHandle = 999L,
                parcel = testParcel(localId = 7, name = "Neon Pulse Club", parcelId = clubUuid),
            )!!,
            parcelName = "Neon Pulse Club",
            regionName = "Mainstage",
            snapshot = ParcelVenueSnapshot(
                graphicsPresetKey = "mid",
                drawDistanceMeters = 96f,
                maxAvatarComplexity = 80_000,
                musicOn = true,
                musicVolume = 0.45f,
                mediaOn = false,
                voiceMuted = true,
                miniMapVisible = false,
            ),
        )
        val fallbackProfile = ParcelVenueProfile(
            key = ParcelVenueKey.fromParcel(
                gridScope = "second_life",
                regionHandle = homeRegionHandle,
                parcel = testParcel(localId = 42, name = "Fallback Lounge", parcelId = UUID(0L, 0L)),
            )!!,
            parcelName = "Fallback Lounge",
            regionName = "Quiet Cove",
            snapshot = ParcelVenueSnapshot(drawDistanceMeters = 192f, musicOn = false),
        )

        val _ = store.upsert(clubProfile)
        val _ = store.upsert(fallbackProfile)

        // Matches by UUID even if localId or regionHandle changed.
        val uuidMatch = store.findMatch(
            gridScope = "second_life",
            parcelId = clubUuid,
            regionHandle = 123456L,
            parcelLocalId = 99,
        )
        assertNotNull(uuidMatch)
        assertEquals("Neon Pulse Club", uuidMatch?.parcelName)
        assertEquals(96f, uuidMatch?.snapshot?.drawDistanceMeters)

        // Matches fallback by (gridScope, regionHandle, parcelLocalId) when UUID is null or zero.
        val fallbackMatch = store.findMatch(
            gridScope = "second_life",
            parcelId = null,
            regionHandle = homeRegionHandle,
            parcelLocalId = 42,
        )
        assertNotNull(fallbackMatch)
        assertEquals("Fallback Lounge", fallbackMatch?.parcelName)
        assertNull(fallbackMatch?.key?.normalizedParcelId)

        // Different grid scope does not match.
        assertNull(
            store.findMatch(
                gridScope = "opensim_local",
                parcelId = clubUuid,
                regionHandle = 999L,
                parcelLocalId = 7,
            ),
        )
    }

    @Test
    fun supportsUpsertPauseAutoRevertAndDeleteAndHandlesMalformedJson() {
        val sp = VenueTestSharedPreferences()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val store = ParcelVenueProfileStore(prefs)
        val uuid = UUID.randomUUID()
        val key = ParcelVenueKey(gridScope = "agni", parcelId = uuid.toString(), regionHandle = 500L, parcelLocalId = 3)

        val _ = store.upsert(
            ParcelVenueProfile(
                key = key,
                parcelName = "Photo Garden",
                regionName = "Sunlit Isle",
                snapshot = ParcelVenueSnapshot(
                    drawDistanceMeters = 999f, // clamped to 512f
                    maxAvatarComplexity = -5, // clamped to 0
                    musicVolume = 2.5f, // clamped to 1f
                ),
            ),
        )
        val loaded = store.findMatch(gridScope = "agni", parcelId = uuid)
        assertNotNull(loaded)
        assertEquals(512f, loaded!!.snapshot.drawDistanceMeters)
        assertEquals(0, loaded.snapshot.maxAvatarComplexity)
        assertEquals(1f, loaded.snapshot.musicVolume)
        assertFalse(loaded.paused)
        assertTrue(loaded.autoRevertOnExit)

        val _ = store.setPaused(key, paused = true)
        assertTrue(store.findMatch(gridScope = "agni", parcelId = uuid)!!.paused)

        val _ = store.setAutoRevert(key, autoRevertOnExit = false)
        assertFalse(store.findMatch(gridScope = "agni", parcelId = uuid)!!.autoRevertOnExit)

        val _ = store.delete(key)
        assertNull(store.findMatch(gridScope = "agni", parcelId = uuid))

        // Corrupt JSON degrades safely to empty list.
        val _ = sp.edit().putString(store.storageKeyFor("agni"), "{not valid json").commit()
        assertTrue(store.loadAll("agni").isEmpty())
    }

    @Test
    fun prefsKeyRegistryIncludesVenueProfilesInBackupExportAndImport() {
        val sourceSp = VenueTestSharedPreferences()
        val sourcePrefs = Prefs(sourceSp, DeviceTierDefaults.STANDARD)
        val sourceStore = ParcelVenueProfileStore(sourcePrefs)
        val agniUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val osgridUuid = UUID.fromString("12345678-1234-1234-1234-1234567890ab")

        val _ = sourceStore.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "second_life", parcelId = agniUuid.toString()),
                parcelName = "Agni Club",
                snapshot = ParcelVenueSnapshot(drawDistanceMeters = 80f, musicVolume = 0.35f),
            ),
        )
        val _ = sourceStore.upsert(
            ParcelVenueProfile(
                key = ParcelVenueKey(gridScope = "osgrid", parcelId = osgridUuid.toString()),
                parcelName = "OSGrid Plaza",
                snapshot = ParcelVenueSnapshot(drawDistanceMeters = 160f, miniMapVisible = true),
            ),
        )

        val agniKey = sourceStore.storageKeyFor("second_life")
        val resolved = PrefsKeyRegistry.resolve(agniKey)
        assertNotNull("Venue profile prefix key must be registered in PrefsKeyRegistry", resolved)
        assertEquals(SettingsCategory.GRIDS_NAVIGATION, resolved?.category)
        assertEquals(PrefValueType.STRING, resolved?.valueType)

        // Export and import into fresh Prefs instance.
        val exported = sourcePrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            categories = setOf(SettingsCategory.GRIDS_NAVIGATION),
        )
        val encoded = SettingsBackupCodec.encode(exported)
        val decoded = (SettingsBackupCodec.decode(encoded) as SettingsBackupParseResult.Success).document
        val targetSp = VenueTestSharedPreferences()
        val targetPrefs = Prefs(targetSp, DeviceTierDefaults.STANDARD)
        val _ = targetPrefs.importSettingsBackup(decoded, setOf(SettingsCategory.GRIDS_NAVIGATION))

        val targetStore = ParcelVenueProfileStore(targetPrefs)
        assertEquals("Agni Club", targetStore.findMatch(gridScope = "second_life", parcelId = agniUuid)?.parcelName)
        assertEquals("OSGrid Plaza", targetStore.findMatch(gridScope = "osgrid", parcelId = osgridUuid)?.parcelName)
        assertEquals(true, targetStore.findMatch(gridScope = "osgrid", parcelId = osgridUuid)?.snapshot?.miniMapVisible)
    }
}
