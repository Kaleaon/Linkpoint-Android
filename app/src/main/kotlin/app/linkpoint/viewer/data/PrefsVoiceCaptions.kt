package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.viewer.voice.VoiceCaptionDisplayMode

var Prefs.voiceLiveCaptionsTranslationEnabled: Boolean
    get() = sp.getBoolean("voice_live_captions_translation_enabled", false)
    set(v) = sp.edit { putBoolean("voice_live_captions_translation_enabled", v) }

var Prefs.voiceLiveCaptionsSpokenLanguageTag: String?
    get() = sp.getString("voice_live_captions_spoken_language_tag", null)?.trim()?.takeIf { it.isNotEmpty() }
    set(v) = sp.edit {
        val normalized = v?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == null) {
            remove("voice_live_captions_spoken_language_tag")
        } else {
            putString("voice_live_captions_spoken_language_tag", normalized)
        }
    }

var Prefs.voiceLiveCaptionsDisplayMode: VoiceCaptionDisplayMode
    get() {
        val raw = sp.getString("voice_live_captions_display_mode", null)
        return VoiceCaptionDisplayMode.entries.firstOrNull { it.name == raw }
            ?: VoiceCaptionDisplayMode.BILINGUAL
    }
    set(v) = sp.edit { putString("voice_live_captions_display_mode", v.name) }
