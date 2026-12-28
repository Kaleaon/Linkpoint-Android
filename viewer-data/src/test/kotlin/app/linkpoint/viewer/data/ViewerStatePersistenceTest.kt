package app.linkpoint.viewer.data

import android.content.SharedPreferences
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

private class TestSharedPreferences : SharedPreferences {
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
            for (k in removals) data.remove(k)
            data.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

class ViewerStatePersistenceTest {

    @Test
    fun cameraBookmarksPersistAcrossRestartAndDeduplicateByName() {
        val sp = TestSharedPreferences()
        val prefs = Prefs(sp)

        val portrait = CameraBookmark(
            id = "bm-1",
            name = "Portrait 50mm",
            yaw = 1.25f,
            pitch = 0.15f,
            distance = 2.4f,
            fovDegrees = 50f,
            mode = CameraMode.ORBIT,
        )
        val wide = CameraBookmark(
            id = "bm-2",
            name = "Studio Wide",
            yaw = -0.8f,
            pitch = 0.4f,
            distance = 6.5f,
            fovDegrees = 85f,
            mode = CameraMode.FREE_PAN,
        )
        var current = CameraBookmarkCodec.addOrReplace(emptyList(), portrait)
        current = CameraBookmarkCodec.addOrReplace(current, wide)
        prefs.saveCameraBookmarks(current)

        val reloaded = Prefs(sp).loadCameraBookmarks()
        assertEquals(listOf(portrait, wide), reloaded)

        // Updating an existing bookmark name replaces it and moves it to the end.
        val updatedPortrait = portrait.copy(id = "bm-3", fovDegrees = 35f)
        val replaced = CameraBookmarkCodec.addOrReplace(reloaded, updatedPortrait)
        prefs.saveCameraBookmarks(replaced)
        assertEquals(listOf(wide, updatedPortrait), Prefs(sp).loadCameraBookmarks())
    }

    @Test
    fun cameraBookmarksAreBoundedToMax50AndHandleCorruptJson() {
        val sp = TestSharedPreferences()
        val prefs = Prefs(sp)

        var list = emptyList<CameraBookmark>()
        for (i in 1..65) {
            list = CameraBookmarkCodec.addOrReplace(
                list,
                CameraBookmark(
                    id = "id-$i",
                    name = "Shot #$i",
                    yaw = i * 0.1f,
                    pitch = 0.2f,
                    distance = 3f,
                    fovDegrees = 60f,
                ),
            )
        }
        assertEquals(CameraBookmarkCodec.MAX_CAMERA_BOOKMARKS, list.size)
        assertEquals("Shot #16", list.first().name)
        assertEquals("Shot #65", list.last().name)

        prefs.saveCameraBookmarks(list)
        val reloaded = Prefs(sp).loadCameraBookmarks()
        assertEquals(50, reloaded.size)
        assertEquals("Shot #16", reloaded.first().name)
        assertEquals("Shot #65", reloaded.last().name)

        // Corrupt JSON fails open to empty list.
        sp.edit().putString("camera_bookmarks_v1", "{not-valid-json").apply()
        assertTrue(Prefs(sp).loadCameraBookmarks().isEmpty())

        // Future schema version fails open to empty list.
        sp.edit().putString("camera_bookmarks_v1", """{"v":99,"items":[{"name":"Future","yaw":0,"pitch":0,"distance":2}]}""").apply()
        assertTrue(Prefs(sp).loadCameraBookmarks().isEmpty())

        // Mixed valid & corrupt entries preserve valid entries and skip corrupt ones.
        sp.edit().putString(
            "camera_bookmarks_v1",
            """{"v":1,"items":[{"name":"","yaw":0,"pitch":0,"distance":2},"bad",{"id":"ok-1","name":"Good","yaw":1.0,"pitch":0.2,"distance":4.0,"fov":55.0,"mode":"UNKNOWN_MODE"}]}""",
        ).apply()
        val partial = Prefs(sp).loadCameraBookmarks()
        assertEquals(1, partial.size)
        assertEquals("Good", partial[0].name)
        assertEquals(CameraMode.ORBIT, partial[0].mode)
    }

    @Test
    fun avatarOverridesPersistWithLruEvictionAt500AndAutoRemoval() {
        val sp = TestSharedPreferences()
        val prefs = Prefs(sp)

        val friendA = UUID.randomUUID()
        val friendB = UUID.randomUUID()
        var map = emptyMap<UUID, AvatarRenderOverride>()
        map = AvatarOverrideCodec.applyLruUpdate(map, friendA, AvatarRenderOverride.ALWAYS_RENDER)
        map = AvatarOverrideCodec.applyLruUpdate(map, friendB, AvatarRenderOverride.ALWAYS_JELLYDOLL)
        prefs.saveAvatarOverrides(map)

        val reloaded = Prefs(sp).loadAvatarOverrides()
        assertEquals(AvatarRenderOverride.ALWAYS_RENDER, reloaded[friendA])
        assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, reloaded[friendB])

        // Setting AUTO removes the override.
        val afterAuto = AvatarOverrideCodec.applyLruUpdate(reloaded, friendB, AvatarRenderOverride.AUTO)
        prefs.saveAvatarOverrides(afterAuto)
        val reloadedAfterAuto = Prefs(sp).loadAvatarOverrides()
        assertFalse(reloadedAfterAuto.containsKey(friendB))
        assertEquals(AvatarRenderOverride.ALWAYS_RENDER, reloadedAfterAuto[friendA])

        // LRU cap at 500: add 500 entries, refresh the oldest (index 0), then add one more.
        // Index 1 (now oldest) must be evicted while index 0 survives.
        val ids = List(502) { UUID(0L, it.toLong() + 1L) }
        var lru = emptyMap<UUID, AvatarRenderOverride>()
        for (i in 0 until 500) {
            lru = AvatarOverrideCodec.applyLruUpdate(lru, ids[i], AvatarRenderOverride.ALWAYS_RENDER)
        }
        // Touch ids[0] so it becomes most recently used.
        lru = AvatarOverrideCodec.applyLruUpdate(lru, ids[0], AvatarRenderOverride.ALWAYS_JELLYDOLL)
        // Adding ids[500] evicts ids[1].
        lru = AvatarOverrideCodec.applyLruUpdate(lru, ids[500], AvatarRenderOverride.ALWAYS_RENDER)
        assertEquals(AvatarOverrideCodec.MAX_AVATAR_OVERRIDES, lru.size)
        assertTrue(lru.containsKey(ids[0]))
        assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, lru[ids[0]])
        assertFalse(lru.containsKey(ids[1]))
        assertTrue(lru.containsKey(ids[500]))

        // Persist and reload; LRU order must be preserved so adding ids[501] evicts ids[2].
        prefs.saveAvatarOverrides(lru)
        val restored = Prefs(sp).loadAvatarOverrides()
        assertEquals(500, restored.size)
        val afterOneMore = AvatarOverrideCodec.applyLruUpdate(restored, ids[501], AvatarRenderOverride.ALWAYS_RENDER)
        assertEquals(500, afterOneMore.size)
        assertFalse(afterOneMore.containsKey(ids[2]))
        assertTrue(afterOneMore.containsKey(ids[0]))
        assertTrue(afterOneMore.containsKey(ids[501]))
    }

    @Test
    fun avatarOverridesAndLayoutPackOverridesFailOpenOnCorruptData() {
        val sp = TestSharedPreferences()
        val prefs = Prefs(sp)

        sp.edit().putString("avatar_overrides_v1", "corrupt!").apply()
        assertTrue(prefs.loadAvatarOverrides().isEmpty())

        val validId = UUID.randomUUID()
        sp.edit().putString(
            "avatar_overrides_v1",
            """{"v":1,"entries":[{"id":"not-a-uuid","override":"ALWAYS_RENDER"},{"id":"$validId","override":"BOGUS"},{"id":"$validId","override":"ALWAYS_RENDER"}]}""",
        ).apply()
        assertEquals(mapOf(validId to AvatarRenderOverride.ALWAYS_RENDER), prefs.loadAvatarOverrides())

        val layoutProps = mapOf(
            "layout.schemaVersion" to "1",
            "layout.packKey" to "lcars",
            "layout.pack.lcars.panel.friends.open" to "false",
        )
        prefs.layoutPackOverrides = layoutProps
        assertEquals(layoutProps, Prefs(sp).layoutPackOverrides)

        sp.edit().putString("layout_pack_overrides_v1", "{bad").apply()
        assertTrue(Prefs(sp).layoutPackOverrides.isEmpty())
    }

    @Test
    fun avatarOverrideCodecDropsNilUuidButKeepsPartialZero() {
        val nil = UUID(0L, 0L)
        val partialZero = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val json = """{"v":1,"entries":[{"id":"$nil","override":"ALWAYS_RENDER"},""" +
            """{"id":"$partialZero","override":"ALWAYS_JELLYDOLL"}]}"""
        assertEquals(
            mapOf(partialZero to AvatarRenderOverride.ALWAYS_JELLYDOLL),
            AvatarOverrideCodec.decode(json),
        )
        assertTrue(
            AvatarOverrideCodec.applyLruUpdate(
                mapOf(nil to AvatarRenderOverride.ALWAYS_RENDER),
                nil,
                AvatarRenderOverride.ALWAYS_JELLYDOLL,
            ).isEmpty(),
        )
        assertFalse(
            AvatarOverrideCodec.encode(
                mapOf(
                    nil to AvatarRenderOverride.ALWAYS_RENDER,
                    partialZero to AvatarRenderOverride.ALWAYS_RENDER,
                ),
            ).contains(nil.toString()),
        )
    }

    @Test
    fun avatarOverrideRecordsRoundTripWithNamesLegacyV1DecodeAndLruCap() {
        val sp = TestSharedPreferences()
        val prefs = Prefs(sp)

        // Default alwaysShowFriends is false, persists true, and is registered for backup/restore.
        assertFalse(prefs.alwaysShowFriends)
        prefs.alwaysShowFriends = true
        assertTrue(Prefs(sp).alwaysShowFriends)
        assertEquals(
            SettingsCategory.GRAPHICS_PHOTOTOOLS,
            PrefsKeyRegistry.resolve("always_show_friends")?.category,
        )

        // Default renderFriendsOnly is false, persists true, and is registered for backup/restore.
        assertFalse(prefs.renderFriendsOnly)
        prefs.renderFriendsOnly = true
        assertTrue(Prefs(sp).renderFriendsOnly)
        assertEquals(
            SettingsCategory.GRAPHICS_PHOTOTOOLS,
            PrefsKeyRegistry.resolve("render_friends_only")?.category,
        )

        // Legacy v:1 payload without name/updatedAt decodes cleanly.
        val legacyId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val legacyJson = """{"v":1,"entries":[{"id":"$legacyId","override":"ALWAYS_RENDER"}]}"""
        val decodedLegacy = AvatarOverrideCodec.decodeRecords(legacyJson)
        assertEquals(1, decodedLegacy.size)
        val legacyRecord = decodedLegacy.getValue(legacyId)
        assertEquals(AvatarRenderOverride.ALWAYS_RENDER, legacyRecord.override)
        assertEquals(null, legacyRecord.displayName)
        assertEquals(0L, legacyRecord.updatedAtMs)

        // Round-trip encoding/decoding preserves optional displayName and updatedAtMs.
        val mayaId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val kaelenId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        var records = emptyMap<UUID, AvatarOverrideRecord>()
        records = AvatarOverrideCodec.applyRecordLruUpdate(
            current = records,
            avatarId = mayaId,
            override = AvatarRenderOverride.ALWAYS_RENDER,
            displayName = "Maya Vance",
            updatedAtMs = 1_700_000_000_000L,
        )
        records = AvatarOverrideCodec.applyRecordLruUpdate(
            current = records,
            avatarId = kaelenId,
            override = AvatarRenderOverride.ALWAYS_JELLYDOLL,
            displayName = "Kaelen Frost",
            updatedAtMs = 1_700_000_100_000L,
        )
        // Updating override without passing a name preserves existing cached name.
        records = AvatarOverrideCodec.applyRecordLruUpdate(
            current = records,
            avatarId = mayaId,
            override = AvatarRenderOverride.ALWAYS_JELLYDOLL,
            displayName = null,
            updatedAtMs = 1_700_000_200_000L,
        )
        prefs.saveAvatarOverrideRecords(records)

        val reloaded = Prefs(sp).loadAvatarOverrideRecords()
        assertEquals(2, reloaded.size)
        assertEquals("Maya Vance", reloaded.getValue(mayaId).displayName)
        assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, reloaded.getValue(mayaId).override)
        assertEquals(1_700_000_200_000L, reloaded.getValue(mayaId).updatedAtMs)
        assertEquals("Kaelen Frost", reloaded.getValue(kaelenId).displayName)

        // 500-entry LRU cap on record updates.
        var lruRecords = emptyMap<UUID, AvatarOverrideRecord>()
        val ids = List(505) { UUID(0L, it.toLong() + 100L) }
        for (i in ids.indices) {
            lruRecords = AvatarOverrideCodec.applyRecordLruUpdate(
                current = lruRecords,
                avatarId = ids[i],
                override = AvatarRenderOverride.ALWAYS_RENDER,
                displayName = "Resident $i",
                updatedAtMs = 1_700_000_000_000L + i,
            )
        }
        assertEquals(AvatarOverrideCodec.MAX_AVATAR_OVERRIDES, lruRecords.size)
        assertFalse(lruRecords.containsKey(ids[0]))
        assertFalse(lruRecords.containsKey(ids[4]))
        assertTrue(lruRecords.containsKey(ids[5]))
        assertTrue(lruRecords.containsKey(ids[504]))
    }
}
