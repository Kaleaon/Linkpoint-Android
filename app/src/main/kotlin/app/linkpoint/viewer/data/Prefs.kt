package app.linkpoint.viewer.data

import app.linkpoint.core.login.AccountKey
import android.content.Context
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.Contacts
import java.util.UUID

/** Small on-device settings store. Passwords are never saved; only the MFA device hash is, when asked. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("linkpoint", Context.MODE_PRIVATE)

    var paletteKey: String
        get() = sp.getString("palette", "ink") ?: "ink"
        set(v) = sp.edit().putString("palette", v).apply()
    var layoutKey: String
        get() = sp.getString("layout", "polished") ?: "polished"
        set(v) = sp.edit().putString("layout", v).apply()
    var gridKey: String
        get() = sp.getString("grid", "agni") ?: "agni"
        set(v) = sp.edit().putString("grid", v).apply()
    var rememberedName: String
        get() = sp.getString("name", "") ?: ""
        set(v) = sp.edit().putString("name", v).apply()
    var remember: Boolean
        get() = sp.getBoolean("remember", true)
        set(v) = sp.edit().putBoolean("remember", v).apply()
    var startLocation: String
        get() = sp.getString("start", "last") ?: "last"
        set(v) = sp.edit().putString("start", v).apply()

    // Sound and media. Defaults: everything on, effects a little under full so a loud sound does not startle.
    var soundOn: Boolean
        get() = sp.getBoolean("sound_on", true)
        set(v) = sp.edit().putBoolean("sound_on", v).apply()
    var soundVolume: Float
        get() = sp.getFloat("sound_volume", 0.8f)
        set(v) = sp.edit().putFloat("sound_volume", v.coerceIn(0f, 1f)).apply()
    var musicOn: Boolean
        get() = sp.getBoolean("music_on", true)
        set(v) = sp.edit().putBoolean("music_on", v).apply()
    var musicVolume: Float
        get() = sp.getFloat("music_volume", 0.6f)
        set(v) = sp.edit().putFloat("music_volume", v.coerceIn(0f, 1f)).apply()

    // Dynamic-sky IBL (Lumiya P3 s31 splice, design §6): the scene's IndirectLight +
    // reflections cubemap + skybox follow the resolved region sky. Default on; off
    // restores the flat-colour skybox and the legacy ambient/directional lighting.
    var dynamicSkyIbl: Boolean
        get() = sp.getBoolean("dynamic_sky_ibl", true)
        set(v) = sp.edit().putBoolean("dynamic_sky_ibl", v).apply()

    // Shadow detail (design §6, E-3 spot shadows): the viewer's
    // RenderShadowDetail — 0 None, 1 Sun/Moon, 2 Sun/Moon + Projectors.
    // Default 2 (viewer default); spot shadows run iff >= 2. Level 1 is
    // currently a no-op in the trunk (sun shadows are a later gap).
    var shadowDetail: Int
        get() = sp.getInt("shadow_detail", app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT)
        set(v) = sp.edit().putInt("shadow_detail", v.coerceIn(0, 2)).apply()

    // Glow / bloom (design §6, E-5): the viewer's RenderGlow — the bloom
    // post-processing effect. Default on (viewer default); off restores
    // the post-processing-off view (materials already output display-ready
    // colour, so nothing else changes).
    var glowOn: Boolean
        get() = sp.getBoolean("glow_on", app.linkpoint.core.scene.GLOW_DEFAULT)
        set(v) = sp.edit().putBoolean("glow_on", v).apply()

    // Object-media auto-play (design §6, Phase 5 playback): the viewer's
    // ParcelMediaAutoPlayEnable (S32, default 1 — 0 no autoplay, 1 autoplay,
    // 2 ask; the trunk reads it as a boolean, on for 1 and 2) and
    // MediaTentativeAutoPlay (default 1). Playback starts only when the
    // entry's auto_play AND both of these are on (isAutoPlayable).
    var mediaAutoPlayEnable: Boolean
        get() = sp.getBoolean("media_auto_play_enable", true)
        set(v) = sp.edit().putBoolean("media_auto_play_enable", v).apply()
    var mediaTentativeAutoPlay: Boolean
        get() = sp.getBoolean("media_tentative_auto_play", true)
        set(v) = sp.edit().putBoolean("media_tentative_auto_play", v).apply()

    /** A random id for this install, hashed into the login's id0/mac fields. */
    val deviceId: String
        get() = sp.getString("device", null) ?: UUID.randomUUID().toString().also { sp.edit().putString("device", it).apply() }

    private val secrets = SecretStore(sp)
    fun mfaHash(grid: String, name: String): String = secrets.get("mfa:" + AccountKey.of(grid, name))
    fun saveMfaHash(grid: String, name: String, hash: String) = secrets.put("mfa:" + AccountKey.of(grid, name), hash)

    fun loadContacts(): List<Contact> = Contacts.decode(sp.getString("contacts", null))
    fun saveContacts(list: List<Contact>) = sp.edit().putString("contacts", Contacts.encode(list)).apply()
}
