package app.linkpoint.viewer.audio

import android.content.SharedPreferences
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.AlertEventClassifier
import app.linkpoint.viewer.PrivacyShieldPolicy
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatTypingSoundOn
import app.linkpoint.viewer.data.saveUiSoundCustomUuids
import app.linkpoint.viewer.data.uiSoundCustomUuids
import app.linkpoint.viewer.data.uiSoundImSplitMigrated
import app.linkpoint.viewer.data.uiSoundMutedEventNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UiSoundPerEventSettingsTest {

    @Test
    fun perEventMuteOverridesSingleEventWhileCategoryMuteOverridesAllChildren() {
        val offlineMuted = AudioSettings().withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)
        assertTrue(offlineMuted.isEffectEnabled(UiSoundEffect.FRIEND_ONLINE))
        assertFalse(offlineMuted.isEffectEnabled(UiSoundEffect.FRIEND_OFFLINE))
        assertTrue(offlineMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_ONLINE) > 0f)
        assertEquals(0f, offlineMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_OFFLINE), 0.0001f)

        val categoryMuted = offlineMuted.withCategoryEnabled(UiSoundCategory.WORLD_EVENTS, false)
        assertFalse(categoryMuted.isEffectEnabled(UiSoundEffect.FRIEND_ONLINE))
        assertFalse(categoryMuted.isEffectEnabled(UiSoundEffect.FRIEND_OFFLINE))
        assertEquals(0f, categoryMuted.effectiveEffectVolume(UiSoundEffect.FRIEND_ONLINE), 0.0001f)

        val masterUiOff = AudioSettings(uiSoundsOn = false)
        assertFalse(masterUiOff.isEffectEnabled(UiSoundEffect.IM_RECEIVED))
        assertEquals(0f, masterUiOff.effectiveEffectVolume(UiSoundEffect.IM_RECEIVED), 0.0001f)
    }

    @Test
    fun uiSoundPolicyRespectsPerEventMuteAndAllowsSiblingEvents() {
        var now = 10_000L
        val policy = UiSoundPolicy(clockMs = { now })
        val settings = AudioSettings().withEffectMuted(UiSoundEffect.FRIEND_OFFLINE, true)

        assertTrue(policy.shouldPlay(UiSoundEffect.FRIEND_ONLINE, settings))
        now += 5_000L
        assertFalse(policy.shouldPlay(UiSoundEffect.FRIEND_OFFLINE, settings))
    }

    @Test
    fun uuidValidatorAcceptsValidUuidAndRejectsMalformedAndSentinels() {
        val valid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        assertEquals(
            UiSoundUuidValidationResult.Valid(valid),
            UiSoundUuidValidator.validateInput("  12345678-1234-4123-8123-123456789ABC  "),
        )
        assertEquals(UiSoundUuidValidationResult.Empty, UiSoundUuidValidator.validateInput("   "))
        assertTrue(UiSoundUuidValidator.validateInput("not-a-uuid") is UiSoundUuidValidationResult.InvalidFormat)
        assertTrue(
            UiSoundUuidValidator.validateInput("00000000-0000-0000-0000-000000000000")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("5748decc-f629-461c-9a36-a35a221fe21f")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("38b86f85-2575-52a9-a531-23108d8da837")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
        assertTrue(
            UiSoundUuidValidator.validateInput("c228d1cf-4b5d-4ba8-84f4-899a0796aa97")
                is UiSoundUuidValidationResult.SentinelUuid,
        )
    }

    @Test
    fun classifyPaymentNoticeRespectsThresholdAndSplitsIncreaseAndDecrease() {
        val payerId = UUID.randomUUID()
        // Default threshold is L$10: L$1..L$9 suppressed
        for (smallAmount in listOf(1, 5, 9)) {
            assertNull(
                "Expected L$$smallAmount incoming payment to be suppressed below default L$10 threshold",
                AlertEventClassifier.classifyPaymentNotice(
                    PaymentNotice(
                        id = smallAmount.toLong(),
                        direction = PaymentDirection.INCOMING,
                        status = PaymentStatus.RECEIVED,
                        targetId = payerId,
                        targetName = "Alice",
                        isResident = true,
                        amount = smallAmount,
                        timestampMs = 1_000L,
                    ),
                ),
            )
            assertNull(
                "Expected L$$smallAmount outgoing payment to be suppressed below default L$10 threshold",
                AlertEventClassifier.classifyPaymentNotice(
                    PaymentNotice(
                        id = 100L + smallAmount,
                        direction = PaymentDirection.OUTGOING,
                        status = PaymentStatus.CONFIRMED,
                        targetId = payerId,
                        targetName = "Vendor",
                        isResident = false,
                        amount = smallAmount,
                        timestampMs = 2_000L,
                    ),
                ),
            )
        }

        // L$10 meets threshold: incoming -> MONEY_INCREASE, outgoing -> MONEY_DECREASE
        val incoming = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 10L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = payerId,
                targetName = "Alice",
                isResident = true,
                amount = 10,
                timestampMs = 3_000L,
            ),
        )
        assertNotNull(incoming)
        assertEquals(UiSoundEffect.MONEY_INCREASE, incoming?.soundEffect)

        val outgoing = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 11L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = payerId,
                targetName = "Vendor",
                isResident = false,
                amount = 10,
                timestampMs = 4_000L,
            ),
        )
        assertNotNull(outgoing)
        assertEquals(UiSoundEffect.MONEY_DECREASE, outgoing?.soundEffect)

        // Threshold 0 allows L$1 payments
        val tinyAllowed = AlertEventClassifier.classifyPaymentNotice(
            PaymentNotice(
                id = 12L,
                direction = PaymentDirection.INCOMING,
                status = PaymentStatus.RECEIVED,
                targetId = payerId,
                targetName = "Alice",
                isResident = true,
                amount = 1,
                timestampMs = 5_000L,
            ),
            moneyChangeThreshold = 0,
        )
        assertNotNull(tinyAllowed)
        assertEquals(UiSoundEffect.MONEY_INCREASE, tinyAllowed?.soundEffect)
    }

    @Test
    fun mutingGroupChatSilencesOnlyGroupChatWhileOtherChatStreamsRemainEnabled() {
        val groupMuted = AudioSettings().withEffectMuted(UiSoundEffect.GROUP_CHAT_MESSAGE, true)

        assertFalse(groupMuted.isEffectEnabled(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertEquals(0f, groupMuted.effectiveEffectVolume(UiSoundEffect.GROUP_CHAT_MESSAGE), 0.0001f)
        assertTrue(groupMuted.isEffectEnabled(UiSoundEffect.IM_RECEIVED))
        assertTrue(groupMuted.isEffectEnabled(UiSoundEffect.VIP_FRIEND_IM))
        assertTrue(groupMuted.isEffectEnabled(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))

        // Shared IM_AND_GROUPS category toggle still silences all four chat streams together.
        val allImMuted = groupMuted.withCategoryEnabled(UiSoundCategory.IM_AND_GROUPS, false)
        assertFalse(allImMuted.isEffectEnabled(UiSoundEffect.IM_RECEIVED))
        assertFalse(allImMuted.isEffectEnabled(UiSoundEffect.VIP_FRIEND_IM))
        assertFalse(allImMuted.isEffectEnabled(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertFalse(allImMuted.isEffectEnabled(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))
    }

    @Test
    fun customSoundUuidOnVipFriendImAppliesOnlyToVipFriendIm() {
        val vipUuid = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        val settings = AudioSettings().withCustomSoundUuid(UiSoundEffect.VIP_FRIEND_IM, vipUuid)

        assertEquals(vipUuid, settings.customSoundUuidFor(UiSoundEffect.VIP_FRIEND_IM))
        assertNull(settings.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))
        assertNull(settings.customSoundUuidFor(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertNull(settings.customSoundUuidFor(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))
    }

    @Test
    fun defaultCooldownBucketsMapSplitChatStreamEffects() {
        assertEquals(UiSoundCooldownBucket.VIP_FRIEND_IM, UiSoundCooldownBucket.defaultFor(UiSoundEffect.VIP_FRIEND_IM))
        assertEquals(UiSoundCooldownBucket.IM_AND_GROUPS, UiSoundCooldownBucket.defaultFor(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertEquals(UiSoundCooldownBucket.PRIVATE_IM, UiSoundCooldownBucket.defaultFor(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))
    }

    @Test
    fun audioSettingsLoadMigratesLegacyImReceivedSettingsOnce() {
        val backing = InMemorySharedPreferences()
        val prefs = Prefs(backing)
        val legacyUuid = UUID.fromString("22345678-1234-4123-8123-123456789abc")
        val existingGroupUuid = UUID.fromString("32345678-1234-4123-8123-123456789abc")

        prefs.uiSoundMutedEventNames = setOf(UiSoundEffect.IM_RECEIVED.name)
        prefs.uiSoundCustomUuids = mapOf(
            UiSoundEffect.IM_RECEIVED.name to legacyUuid.toString(),
            UiSoundEffect.GROUP_CHAT_MESSAGE.name to existingGroupUuid.toString(),
        )
        assertFalse(prefs.uiSoundImSplitMigrated)

        val migrated = AudioSettings.load(prefs)
        assertTrue(prefs.uiSoundImSplitMigrated)
        assertTrue(UiSoundEffect.IM_RECEIVED in migrated.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.VIP_FRIEND_IM in migrated.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.GROUP_CHAT_MESSAGE in migrated.mutedUiSoundEffects)
        assertTrue(UiSoundEffect.CONFERENCE_CHAT_MESSAGE in migrated.mutedUiSoundEffects)

        assertEquals(legacyUuid, migrated.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))
        assertEquals(legacyUuid, migrated.customSoundUuidFor(UiSoundEffect.VIP_FRIEND_IM))
        assertEquals(existingGroupUuid, migrated.customSoundUuidFor(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertEquals(legacyUuid, migrated.customSoundUuidFor(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))

        // Subsequent changes after migration must NOT be overwritten on reload.
        prefs.uiSoundMutedEventNames = setOf(UiSoundEffect.IM_RECEIVED.name)
        prefs.uiSoundCustomUuids = mapOf(UiSoundEffect.IM_RECEIVED.name to legacyUuid.toString())

        val reloaded = AudioSettings.load(prefs)
        assertTrue(UiSoundEffect.IM_RECEIVED in reloaded.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.VIP_FRIEND_IM in reloaded.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.GROUP_CHAT_MESSAGE in reloaded.mutedUiSoundEffects)
        assertFalse(UiSoundEffect.CONFERENCE_CHAT_MESSAGE in reloaded.mutedUiSoundEffects)
        assertEquals(legacyUuid, reloaded.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))
        assertNull(reloaded.customSoundUuidFor(UiSoundEffect.VIP_FRIEND_IM))
        assertNull(reloaded.customSoundUuidFor(UiSoundEffect.GROUP_CHAT_MESSAGE))
        assertNull(reloaded.customSoundUuidFor(UiSoundEffect.CONFERENCE_CHAT_MESSAGE))
    }

    @Test
    fun audioSettingsLoadIsolatesCustomUiSoundUuidsPerGridAndMigratesLegacyGlobalKeyLazily() {
        val backing = InMemorySharedPreferences()
        val legacyImUuid = UUID.fromString("42345678-1234-4123-8123-123456789abc")
        val osgridMoneyUuid = UUID.fromString("52345678-1234-4123-8123-123456789abc")
        val _ = backing.edit()
            .putString("ui_sound_custom_uuids", "${UiSoundEffect.IM_RECEIVED.name}=$legacyImUuid")
            .commit()

        val prefs = Prefs(backing)
        val agniScope = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridScope = GridCacheKey.fromGrid(Grid.OSGRID)
        prefs.activeGridCacheKey = agniScope

        val agniLoaded = AudioSettings.load(prefs)
        assertEquals(legacyImUuid, agniLoaded.customSoundUuidFor(UiSoundEffect.IM_RECEIVED))
        assertEquals(legacyImUuid, agniLoaded.customSoundUuidFor(UiSoundEffect.VIP_FRIEND_IM))
        assertFalse(backing.contains("ui_sound_custom_uuids"))
        assertTrue(backing.contains("${Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX}$agniScope"))

        // Switching active grid scope isolates custom UI sounds cleanly without leaking Agni's map.
        prefs.activeGridCacheKey = osgridScope
        val osgridInitial = AudioSettings.load(prefs)
        assertTrue(osgridInitial.customUiSoundUuids.isEmpty())

        prefs.saveUiSoundCustomUuids(mapOf(UiSoundEffect.MONEY_INCREASE.name to osgridMoneyUuid.toString()), osgridScope)
        val osgridLoaded = AudioSettings.loadCustomUiSoundUuids(prefs, osgridScope)
        assertEquals(mapOf(UiSoundEffect.MONEY_INCREASE to osgridMoneyUuid), osgridLoaded)

        val agniReloaded = AudioSettings.loadCustomUiSoundUuids(prefs, agniScope)
        assertEquals(legacyImUuid, agniReloaded[UiSoundEffect.IM_RECEIVED])
        assertNull(agniReloaded[UiSoundEffect.MONEY_INCREASE])
    }

    @Test
    fun privacyShieldSuppressesSplitChatStreamAlertSounds() {
        for (effect in listOf(
            UiSoundEffect.IM_RECEIVED,
            UiSoundEffect.VIP_FRIEND_IM,
            UiSoundEffect.GROUP_CHAT_MESSAGE,
            UiSoundEffect.CONFERENCE_CHAT_MESSAGE,
        )) {
            assertTrue(
                "Expected $effect to be suppressed while Privacy Shield is active",
                PrivacyShieldPolicy.shouldSuppressAlertSound(effect, privacyShieldActive = true),
            )
            assertFalse(
                "Expected $effect not to be suppressed while Privacy Shield is inactive",
                PrivacyShieldPolicy.shouldSuppressAlertSound(effect, privacyShieldActive = false),
            )
        }
    }

    @Test
    fun chatTypingSoundDefaultsMutedAndPersistsToggleAndCustomUuid() {
        val prefs = Prefs(InMemorySharedPreferences())
        assertFalse("Fresh install must default chatTypingSoundOn to false", prefs.chatTypingSoundOn)

        val fresh = AudioSettings.load(prefs)
        assertFalse(fresh.chatTypingSoundOn)
        assertTrue(UiSoundEffect.CHAT_TYPING in fresh.mutedUiSoundEffects)
        assertFalse(fresh.isEffectEnabled(UiSoundEffect.CHAT_TYPING))
        assertEquals(0f, fresh.effectiveEffectVolume(UiSoundEffect.CHAT_TYPING), 0.0001f)
        // Regular chat chimes remain enabled on fresh install.
        assertTrue(fresh.isEffectEnabled(UiSoundEffect.CHAT_MESSAGE))

        val customUuid = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val enabled = fresh
            .withEffectMuted(UiSoundEffect.CHAT_TYPING, false)
            .withCustomSoundUuid(UiSoundEffect.CHAT_TYPING, customUuid)
        assertTrue(enabled.chatTypingSoundOn)
        assertTrue(enabled.isEffectEnabled(UiSoundEffect.CHAT_TYPING))
        assertEquals(customUuid, enabled.customSoundUuidFor(UiSoundEffect.CHAT_TYPING))
        assertNull(enabled.customSoundUuidFor(UiSoundEffect.CHAT_MESSAGE))

        prefs.chatTypingSoundOn = enabled.chatTypingSoundOn
        prefs.uiSoundMutedEventNames = enabled.mutedUiSoundEffects.mapTo(LinkedHashSet()) { it.name }
        prefs.uiSoundCustomUuids = enabled.customUiSoundUuids.entries.associate { (e, id) -> e.name to id.toString() }

        val reloaded = AudioSettings.load(prefs)
        assertTrue(reloaded.chatTypingSoundOn)
        assertFalse(UiSoundEffect.CHAT_TYPING in reloaded.mutedUiSoundEffects)
        assertEquals(customUuid, reloaded.customSoundUuidFor(UiSoundEffect.CHAT_TYPING))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
            @Suppress("UNCHECKED_CAST")
            return (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply {
                if (key != null) {
                    val _ = removals.add(key)
                }
            }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for (k in removals) {
                    val _ = data.remove(k)
                }
                data.putAll(pending)
            }
        }
    }
}
