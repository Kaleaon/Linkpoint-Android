package app.linkpoint.viewer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.net.EndpointPolicy

// Settings snapshot, backup export/import, category reset, and rollback restoration helpers.

/**
 * Captures a read-only snapshot of all currently persisted, allowlisted preferences in
 * [categories]. Excluded keys (secrets, device ID, ToS flags, ephemeral caches) are never read.
 */
fun Prefs.captureSettingsSnapshot(
    categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
): Map<SettingsCategory, Map<String, TypedPrefValue>> {
    val result = LinkedHashMap<SettingsCategory, LinkedHashMap<String, TypedPrefValue>>()
    for (cat in SettingsCategory.entries) {
        if (cat in categories) {
            result[cat] = LinkedHashMap()
        }
    }
    val allEntries = sp.all
    for ((key, rawValue) in allEntries) {
        val resolved = PrefsKeyRegistry.resolve(key) ?: continue
        if (resolved.category !in categories) continue
        val typed = TypedPrefValue.fromRaw(rawValue, resolved.valueType) ?: continue
        result[resolved.category]?.set(key, typed)
    }
    if (blobStore.isFileBacked) {
        for (namespace in PrefsBlobNamespace.forBackupCategories(categories)) {
            for ((scopeKey, payload) in blobStore.listEntries(namespace)) {
                val prefKey = "${namespace.legacyPrefix}$scopeKey"
                val resolved = PrefsKeyRegistry.resolve(prefKey) ?: continue
                if (resolved.category !in categories) continue
                result[resolved.category]?.set(prefKey, TypedPrefValue.StringVal(payload))
            }
        }
    }
    if (localeSp !== sp && SettingsCategory.APPEARANCE_UI in categories && localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG)) {
        val tag = localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "") ?: ""
        result[SettingsCategory.APPEARANCE_UI]?.set(Prefs.KEY_APP_LANGUAGE_TAG, TypedPrefValue.StringVal(tag))
    }
    return result
}

/**
 * Builds a versioned [SettingsBackupDocument] containing only allowlisted non-secret keys
 * belonging to [categories].
 */
fun Prefs.exportSettingsBackup(
    appVersion: String,
    categories: Set<SettingsCategory> = SettingsCategory.entries.toSet(),
    now: java.time.Instant = java.time.Instant.now(),
): SettingsBackupDocument = SettingsBackupDocument(
    schemaVersion = SettingsBackupCodec.CURRENT_SCHEMA_VERSION,
    exportedAtUtc = now.toString(),
    appVersion = appVersion,
    categories = captureSettingsSnapshot(categories),
)

/**
 * Applies only [selectedCategories] from a validated [document], returning a
 * [SettingsImportResult] with an in-memory rollback snapshot for undo.
 *
 * Any key outside [PrefsKeyRegistry] or mismatched with its category/type is rejected
 * before any write occurs.
 */
fun Prefs.importSettingsBackup(
    document: SettingsBackupDocument,
    selectedCategories: Set<SettingsCategory>,
    syncActiveGridCacheKey: Boolean = true,
    commit: Boolean = false,
): SettingsImportResult {
    val validatedEntries = LinkedHashMap<String, TypedPrefValue>()
    val appliedCategories = LinkedHashSet<SettingsCategory>()
    for (category in SettingsCategory.entries) {
        if (category !in selectedCategories) continue
        val entries = document.categories[category] ?: continue
        appliedCategories += category
        for ((key, typed) in entries) {
            val resolved = PrefsKeyRegistry.resolve(key)
                ?: throw IllegalArgumentException("Refusing to import non-allowlisted key '$key'")
            require(resolved.category == category) {
                "Refusing to import key '$key' into wrong category '${category.wireKey}'"
            }
            require(typed.type == resolved.valueType) {
                "Refusing to import key '$key' with mismatched type '${typed.type.wireName}'"
            }
            if (key == Prefs.KEY_BUG_UPLOAD_ENDPOINT) {
                val rawEndpoint = (typed as TypedPrefValue.StringVal).value.trim()
                require(
                    rawEndpoint.isEmpty() ||
                        ViewerDataHostBridge.isValidBugReportEndpoint(rawEndpoint, EndpointPolicy.PUBLIC_ONLY),
                ) {
                    "Refusing to import disallowed bug_upload_endpoint under public-only policy"
                }
            }
            validatedEntries[key] = typed
        }
    }
    val rollback = SettingsRollbackSnapshot(
        categories = appliedCategories,
        previousValues = captureSettingsSnapshot(appliedCategories),
    )
    // Map legacy app_locale_tags backup entries into the canonical app_language_tag key
    // so old backups import cleanly without keeping dual locale keys in SharedPreferences.
    val legacyLocaleEntry = validatedEntries.remove(Prefs.KEY_APP_LOCALE_TAGS) as? TypedPrefValue.StringVal
    var clearLegacyLocaleKey = legacyLocaleEntry != null
    if (legacyLocaleEntry != null) {
        val existingCanonical = (validatedEntries[Prefs.KEY_APP_LANGUAGE_TAG] as? TypedPrefValue.StringVal)?.value
        if (existingCanonical.isNullOrBlank()) {
            val mappedTag = ViewerDataHostBridge.normalizeStoredLanguageTag(legacyLocaleEntry.value)
            validatedEntries[Prefs.KEY_APP_LANGUAGE_TAG] = TypedPrefValue.StringVal(mappedTag)
        }
    } else if (Prefs.KEY_APP_LANGUAGE_TAG in validatedEntries) {
        val canonicalRaw = (validatedEntries[Prefs.KEY_APP_LANGUAGE_TAG] as? TypedPrefValue.StringVal)?.value
        if (canonicalRaw != null) {
            validatedEntries[Prefs.KEY_APP_LANGUAGE_TAG] = TypedPrefValue.StringVal(
                ViewerDataHostBridge.normalizeStoredLanguageTag(canonicalRaw),
            )
        }
        clearLegacyLocaleKey = true
    }
    // Map legacy hide_self_in_mouselook backup entries when mouselook_self_visibility is absent
    // so restoring an older backup updates the canonical enum key cleanly.
    val legacyMouselookEntry = validatedEntries["hide_self_in_mouselook"] as? TypedPrefValue.BooleanVal
    if (legacyMouselookEntry != null && "mouselook_self_visibility" !in validatedEntries) {
        val mappedMode = if (legacyMouselookEntry.value) {
            MouselookSelfVisibility.HIDE_ALL
        } else {
            MouselookSelfVisibility.SHOW_ALL
        }
        validatedEntries["mouselook_self_visibility"] = TypedPrefValue.StringVal(mappedMode.storageKey)
    }
    var clearChatTranslationTargetLang = false
    if (SettingsCategory.SOCIAL_AO in appliedCategories) {
        val importedTarget = validatedEntries[Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG] as? TypedPrefValue.StringVal
        val normalizedTarget = importedTarget?.let {
            app.linkpoint.core.chat.SupportedTranslationLanguages.normalizeCode(it.value)
        }
        if (normalizedTarget != null) {
            validatedEntries[Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG] = TypedPrefValue.StringVal(normalizedTarget)
        } else {
            val _ = validatedEntries.remove(Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG)
            clearChatTranslationTargetLang = true
        }
    }
    val navLayoutKeysToRemove = LinkedHashSet<String>()
    if (SettingsCategory.APPEARANCE_UI in appliedCategories) {
        val navOrderEntry = validatedEntries.remove(KEY_NAV_LAYOUT_ORDER) as? TypedPrefValue.StringVal
        val navHiddenEntry = validatedEntries.remove(KEY_NAV_LAYOUT_HIDDEN) as? TypedPrefValue.StringVal
        val navCompactSlotsEntry = validatedEntries.remove(KEY_NAV_LAYOUT_COMPACT_SLOTS) as? TypedPrefValue.IntVal
        val legacyCompactGroupsEntry = validatedEntries.remove(KEY_COMPACT_GROUPS_SLOT) as? TypedPrefValue.StringVal

        val hasCanonicalNavKey = navOrderEntry != null || navHiddenEntry != null || navCompactSlotsEntry != null
        val legacySlot = NavigationLayoutSettings.normalizeKey(legacyCompactGroupsEntry?.value)
            ?.takeIf { it in NavigationLayoutSettings.COMPACT_SWAPPABLE_SLOT_KEYS }

        if (hasCanonicalNavKey) {
            val decodedOrder = NavigationLayoutSettings.decodeKeyList(navOrderEntry?.value)
            val decodedHidden = NavigationLayoutSettings.decodeKeyList(navHiddenEntry?.value).toSet()
            val compactSlots = navCompactSlotsEntry?.value ?: NavigationLayoutSettings.DEFAULT_COMPACT_PRIMARY_SLOTS
            val baseSettings = NavigationLayoutSettings(
                destinationOrder = if (decodedOrder.isEmpty() && legacySlot != null) {
                    NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER
                } else {
                    decodedOrder
                },
                hiddenDestinationKeys = decodedHidden,
                compactPrimarySlots = compactSlots,
            )
            val normalized = if (decodedOrder.isEmpty() && legacySlot != null) {
                baseSettings.swap(legacySlot, NavigationLayoutSettings.KEY_GROUPS)
            } else {
                baseSettings.normalized()
            }
            validatedEntries[KEY_NAV_LAYOUT_ORDER] = TypedPrefValue.StringVal(
                NavigationLayoutSettings.encodeKeyList(normalized.destinationOrder),
            )
            val encodedHidden = NavigationLayoutSettings.encodeKeyList(normalized.hiddenDestinationKeys)
            if (encodedHidden.isEmpty()) {
                navLayoutKeysToRemove += KEY_NAV_LAYOUT_HIDDEN
            } else {
                validatedEntries[KEY_NAV_LAYOUT_HIDDEN] = TypedPrefValue.StringVal(encodedHidden)
            }
            validatedEntries[KEY_NAV_LAYOUT_COMPACT_SLOTS] = TypedPrefValue.IntVal(normalized.compactPrimarySlots)
            navLayoutKeysToRemove += KEY_COMPACT_GROUPS_SLOT
        } else if (legacySlot != null) {
            val migrated = NavigationLayoutSettings(
                destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
                hiddenDestinationKeys = emptySet(),
                compactPrimarySlots = NavigationLayoutSettings.DEFAULT_COMPACT_PRIMARY_SLOTS,
            ).swap(legacySlot, NavigationLayoutSettings.KEY_GROUPS)
            validatedEntries[KEY_NAV_LAYOUT_ORDER] = TypedPrefValue.StringVal(
                NavigationLayoutSettings.encodeKeyList(migrated.destinationOrder),
            )
            validatedEntries[KEY_NAV_LAYOUT_COMPACT_SLOTS] = TypedPrefValue.IntVal(migrated.compactPrimarySlots)
            navLayoutKeysToRemove += KEY_NAV_LAYOUT_HIDDEN
            navLayoutKeysToRemove += KEY_COMPACT_GROUPS_SLOT
        } else {
            navLayoutKeysToRemove += KEY_NAV_LAYOUT_ORDER
            navLayoutKeysToRemove += KEY_NAV_LAYOUT_HIDDEN
            navLayoutKeysToRemove += KEY_NAV_LAYOUT_COMPACT_SLOTS
            navLayoutKeysToRemove += KEY_COMPACT_GROUPS_SLOT
        }
    }
    val appliedEntryCount = validatedEntries.size
    val importedLocaleEntry = if (localeSp !== sp) {
        validatedEntries.remove(Prefs.KEY_APP_LANGUAGE_TAG) as? TypedPrefValue.StringVal
    } else {
        null
    }
    val legacyBlobKeysToRemove = LinkedHashSet<String>()
    if (blobStore.isFileBacked) {
        val iter = validatedEntries.entries.iterator()
        while (iter.hasNext()) {
            val (key, typed) = iter.next()
            val match = PrefsBlobNamespace.fromBackupKey(key) ?: continue
            val stringVal = typed as? TypedPrefValue.StringVal ?: continue
            val (namespace, scopeKey) = match
            if (blobStore.write(namespace, scopeKey, stringVal.value)) {
                iter.remove()
                if (sp.contains(key)) {
                    legacyBlobKeysToRemove += key
                }
            }
        }
    }
    if (importedLocaleEntry != null) {
        localeSp.edit(commit = commit) { putString(Prefs.KEY_APP_LANGUAGE_TAG, importedLocaleEntry.value) }
    }
    if (
        validatedEntries.isNotEmpty() ||
        legacyBlobKeysToRemove.isNotEmpty() ||
        clearLegacyLocaleKey ||
        importedLocaleEntry != null ||
        clearChatTranslationTargetLang ||
        navLayoutKeysToRemove.isNotEmpty()
    ) {
        editPrefs(commit = commit) {
            for ((key, typed) in validatedEntries) {
                writeTypedPref(key, typed)
            }
            for (legacyKey in legacyBlobKeysToRemove) {
                remove(legacyKey)
            }
            if (importedLocaleEntry != null) {
                remove(Prefs.KEY_APP_LANGUAGE_TAG)
            }
            if (clearLegacyLocaleKey) {
                remove(Prefs.KEY_APP_LOCALE_TAGS)
            }
            if (clearChatTranslationTargetLang) {
                remove(Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG)
            }
            for (key in navLayoutKeysToRemove) {
                remove(key)
            }
        }
    }
    if (syncActiveGridCacheKey && SettingsCategory.GRIDS_NAVIGATION in appliedCategories) {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }
    return SettingsImportResult(
        appliedCategories = appliedCategories,
        appliedEntryCount = appliedEntryCount,
        rollbackSnapshot = rollback,
    )
}

/**
 * Removes all allowlisted preference keys belonging to [categories] so getters fall back to
 * their built-in defaults. Returns an in-memory [SettingsRollbackSnapshot] for undo.
 *
 * Never removes Keystore secrets (`pwd:*`, `mfa:*`, `local_grid_access_code`,
 * `mcp_bearer_token`, `mcp_relay_token`), `device`, or `tos_accepted_*`.
 */
fun Prefs.resetSettingsCategories(
    categories: Set<SettingsCategory>,
    syncActiveGridCacheKey: Boolean = true,
): SettingsRollbackSnapshot {
    val rollback = SettingsRollbackSnapshot(
        categories = categories.toSet(),
        previousValues = captureSettingsSnapshot(categories),
    )
    val keysToRemove = LinkedHashSet<String>()
    for (cat in categories) {
        keysToRemove.addAll(PrefsKeyRegistry.exactKeysFor(cat))
    }
    for (storedKey in sp.all.keys) {
        val resolved = PrefsKeyRegistry.resolve(storedKey) ?: continue
        if (resolved.category in categories) {
            keysToRemove += storedKey
        }
    }
    if (blobStore.isFileBacked) {
        val blobNamespaces = PrefsBlobNamespace.forBackupCategories(categories)
        if (blobNamespaces.isNotEmpty()) {
            val _ = blobStore.deleteAll(blobNamespaces)
        }
    }
    if (keysToRemove.isNotEmpty()) {
        sp.edit {
            for (key in keysToRemove) {
                if (!PrefsKeyRegistry.isExcludedKey(key)) {
                    remove(key)
                }
            }
        }
    }
    if (localeSp !== sp && SettingsCategory.APPEARANCE_UI in categories) {
        localeSp.edit { remove(Prefs.KEY_APP_LANGUAGE_TAG) }
    }
    if (syncActiveGridCacheKey && SettingsCategory.GRIDS_NAVIGATION in categories) {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }
    return rollback
}

/**
 * Restores the exact allowlisted preference state captured in [snapshot], removing any keys
 * added to [SettingsRollbackSnapshot.categories] since the snapshot was taken and writing
 * back every previously stored key-value pair. Excluded keys are never touched.
 */
fun Prefs.restoreSettingsRollback(
    snapshot: SettingsRollbackSnapshot,
    syncActiveGridCacheKey: Boolean = true,
) {
    val keysToRemove = LinkedHashSet<String>()
    for (cat in snapshot.categories) {
        keysToRemove.addAll(PrefsKeyRegistry.exactKeysFor(cat))
    }
    for (storedKey in sp.all.keys) {
        val resolved = PrefsKeyRegistry.resolve(storedKey) ?: continue
        if (resolved.category in snapshot.categories) {
            keysToRemove += storedKey
        }
    }
    if (blobStore.isFileBacked) {
        val blobNamespaces = PrefsBlobNamespace.forBackupCategories(snapshot.categories)
        if (blobNamespaces.isNotEmpty()) {
            val _ = blobStore.deleteAll(blobNamespaces)
        }
    }
    editPrefs {
        for (key in keysToRemove) {
            if (!PrefsKeyRegistry.isExcludedKey(key)) {
                remove(key)
            }
        }
        for ((cat, entries) in snapshot.previousValues) {
            if (cat !in snapshot.categories) continue
            for ((key, typed) in entries) {
                if (localeSp !== sp && key == Prefs.KEY_APP_LANGUAGE_TAG) continue
                val resolved = PrefsKeyRegistry.resolve(key) ?: continue
                if (resolved.category == cat && resolved.valueType == typed.type) {
                    val blobMatch = if (blobStore.isFileBacked) PrefsBlobNamespace.fromBackupKey(key) else null
                    if (blobMatch != null && typed is TypedPrefValue.StringVal) {
                        val _ = blobStore.write(blobMatch.first, blobMatch.second, typed.value)
                    } else {
                        writeTypedPref(key, typed)
                    }
                }
            }
        }
    }
    if (localeSp !== sp && SettingsCategory.APPEARANCE_UI in snapshot.categories) {
        val previousLocale = snapshot.previousValues[SettingsCategory.APPEARANCE_UI]
            ?.get(Prefs.KEY_APP_LANGUAGE_TAG) as? TypedPrefValue.StringVal
        localeSp.edit {
            if (previousLocale != null) {
                putString(Prefs.KEY_APP_LANGUAGE_TAG, previousLocale.value)
            } else {
                remove(Prefs.KEY_APP_LANGUAGE_TAG)
            }
        }
    }
    if (syncActiveGridCacheKey && SettingsCategory.GRIDS_NAVIGATION in snapshot.categories) {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }
}

private fun SharedPreferences.Editor.writeTypedPref(key: String, typed: TypedPrefValue) {
    when (typed) {
        is TypedPrefValue.StringVal -> putString(key, typed.value)
        is TypedPrefValue.BooleanVal -> putBoolean(key, typed.value)
        is TypedPrefValue.IntVal -> putInt(key, typed.value)
        is TypedPrefValue.LongVal -> putLong(key, typed.value)
        is TypedPrefValue.FloatVal -> putFloat(key, typed.value)
    }
}
