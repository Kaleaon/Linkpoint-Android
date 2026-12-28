package app.linkpoint.viewer.data

// GriefGuard chat, IM, script dialog, inventory offer, and teleport lure anti-spam preferences.

/** Master toggle for GriefGuard communication anti-spam protection (default on). */
var Prefs.antiSpamEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_ANTI_SPAM_ENABLED, true)
    set(v) = editPrefs { putBoolean(Prefs.KEY_ANTI_SPAM_ENABLED, v) }

/** Rolling-window per-source event burst threshold before auto-quarantine (default 10). */
var Prefs.antiSpamEventThreshold: Int
    get() = sp.getInt(Prefs.KEY_ANTI_SPAM_EVENT_THRESHOLD, Prefs.DEFAULT_ANTI_SPAM_EVENT_THRESHOLD)
        .coerceIn(Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD, Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD)
    set(v) = editPrefs {
        putInt(
            Prefs.KEY_ANTI_SPAM_EVENT_THRESHOLD,
            v.coerceIn(Prefs.MIN_ANTI_SPAM_EVENT_THRESHOLD, Prefs.MAX_ANTI_SPAM_EVENT_THRESHOLD),
        )
    }

/** Rolling detection window length in seconds for communication bursts (default 2s). */
var Prefs.antiSpamWindowSeconds: Int
    get() = sp.getInt(Prefs.KEY_ANTI_SPAM_WINDOW_SECONDS, Prefs.DEFAULT_ANTI_SPAM_WINDOW_SECONDS)
        .coerceIn(Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS, Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS)
    set(v) = editPrefs {
        putInt(
            Prefs.KEY_ANTI_SPAM_WINDOW_SECONDS,
            v.coerceIn(Prefs.MIN_ANTI_SPAM_WINDOW_SECONDS, Prefs.MAX_ANTI_SPAM_WINDOW_SECONDS),
        )
    }

/** Maximum newline characters allowed in a single chat or IM message (default 70). */
var Prefs.antiSpamNewlineCap: Int
    get() = sp.getInt(Prefs.KEY_ANTI_SPAM_NEWLINE_CAP, Prefs.DEFAULT_ANTI_SPAM_NEWLINE_CAP)
        .coerceIn(Prefs.MIN_ANTI_SPAM_NEWLINE_CAP, Prefs.MAX_ANTI_SPAM_NEWLINE_CAP)
    set(v) = editPrefs {
        putInt(
            Prefs.KEY_ANTI_SPAM_NEWLINE_CAP,
            v.coerceIn(Prefs.MIN_ANTI_SPAM_NEWLINE_CAP, Prefs.MAX_ANTI_SPAM_NEWLINE_CAP),
        )
    }

/** Opt-in toggle to apply anti-spam checks to objects owned by the resident (Firestorm `FSUseAntiSpamMine`, default off). */
var Prefs.antiSpamIncludeOwnObjects: Boolean
    get() = sp.getBoolean(Prefs.KEY_ANTI_SPAM_INCLUDE_OWN_OBJECTS, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_ANTI_SPAM_INCLUDE_OWN_OBJECTS, v) }
