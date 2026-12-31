package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import java.util.Locale
import java.util.UUID

// Custom grid management, contacts storage, and RLVa trust policy preferences.

fun Prefs.loadCustomGrids(): List<Grid> = Grid.decodeCustomList(sp.getString("custom_grids", null))
fun Prefs.saveCustomGrids(list: List<Grid>) = editPrefs { putString("custom_grids", Grid.encodeCustomList(list)) }

fun Prefs.addCustomGrid(grid: Grid): List<Grid> {
    val normalizedUrl = runCatching { LoginClient.normalizeLoginUri(grid.loginUrl) }.getOrDefault(grid.loginUrl)
    val normalizedGrid = if (normalizedUrl != grid.loginUrl) grid.copy(loginUrl = normalizedUrl) else grid
    val incomingKey = normalizedGrid.key.trim().lowercase(Locale.US)
    val incomingScope = GridCacheKey.fromGrid(normalizedGrid)
    val existing = loadCustomGrids()
    val matching = existing.filter {
        it.key.trim().lowercase(Locale.US) == incomingKey ||
            (normalizedUrl.isNotEmpty() && it.loginUrl.equals(normalizedUrl, ignoreCase = true)) ||
            GridCacheKey.fromGrid(it) == incomingScope
    }
    require(
        matching.all {
            it.tlsFingerprintSha256 == null || (
                it.tlsFingerprintSha256 == normalizedGrid.tlsFingerprintSha256 &&
                    it.loginUrl.equals(normalizedUrl, ignoreCase = true) &&
                    !normalizedGrid.allowCleartextCaps && !normalizedGrid.allowInsecureTls
                )
        },
    ) { "Remove the pinned grid and pair again to change its fingerprint or transport." }
    val updated = existing.filterNot {
        it.key.trim().lowercase(Locale.US) == incomingKey ||
            (normalizedUrl.isNotEmpty() && it.loginUrl == normalizedUrl) ||
            GridCacheKey.fromGrid(it) == incomingScope
    } + normalizedGrid
    saveCustomGrids(updated)
    return loadCustomGrids()
}

fun Prefs.updateCustomGrid(existingKey: String, updatedGrid: Grid): List<Grid> {
    val cleanExistingKey = existingKey.trim().lowercase(Locale.US)
    require(cleanExistingKey.isNotEmpty()) { "Custom grid key cannot be blank." }
    require(cleanExistingKey !in Grid.PRESET_KEYS) { "Preset grids cannot be edited." }
    val existing = loadCustomGrids()
    val existingIndex = existing.indexOfFirst { it.key.trim().lowercase(Locale.US) == cleanExistingKey }
    require(existingIndex >= 0) { "Custom grid not found: $existingKey" }
    val normalizedUrl = runCatching { LoginClient.normalizeLoginUri(updatedGrid.loginUrl) }.getOrDefault(updatedGrid.loginUrl)
    val preservedKey = existing[existingIndex].key
    val replacement = updatedGrid.copy(
        key = preservedKey,
        loginUrl = normalizedUrl,
    )
    val existingGrid = existing[existingIndex]
    require(
        existingGrid.tlsFingerprintSha256 == null || (
            existingGrid.tlsFingerprintSha256 == replacement.tlsFingerprintSha256 &&
                existingGrid.loginUrl.equals(normalizedUrl, ignoreCase = true) &&
                !replacement.allowCleartextCaps && !replacement.allowInsecureTls
            ),
    ) { "Remove the pinned grid and pair again to change its fingerprint or transport." }
    val oldScope = GridCacheKey.fromGrid(existingGrid)
    val incomingScope = GridCacheKey.fromGrid(replacement)
    val duplicateOther = existing.withIndex().any { (index, other) ->
        index != existingIndex && (
            (normalizedUrl.isNotEmpty() && other.loginUrl.equals(normalizedUrl, ignoreCase = true)) ||
                GridCacheKey.fromGrid(other) == incomingScope
            )
    }
    require(!duplicateOther) { "Another custom grid already uses this login URI." }
    val updated = existing.toMutableList().apply {
        this[existingIndex] = replacement
    }
    val oldScopeInUse = updated.any { GridCacheKey.fromGrid(it) == oldScope } ||
        Grid.ALL.any { GridCacheKey.fromGrid(it) == oldScope }
    val keysToPurge = if (oldScope != incomingScope && !oldScopeInUse) {
        val purgeScopes = setOf(oldScope)
        if (blobStore.isFileBacked) {
            val _ = blobStore.deleteByGridScopes(purgeScopes)
        }
        sp.all.keys.filter { storedKey -> matchesScopedGridPrefKey(storedKey, purgeScopes) }
    } else {
        emptyList()
    }
    editPrefs {
        putString("custom_grids", Grid.encodeCustomList(updated))
        for (storedKey in keysToPurge) {
            remove(storedKey)
        }
    }
    return loadCustomGrids()
}

private fun Prefs.matchesScopedGridPrefKey(storedKey: String, scopes: Set<String>): Boolean {
    if (scopes.isEmpty()) return false
    return matchesFixedSuffixScopedKey(storedKey, "mute_raw_", scopes) ||
        matchesFixedSuffixScopedKey(storedKey, "mute_crc_", scopes) ||
        matchesFixedSuffixScopedKey(storedKey, "notifications_", scopes) ||
        matchesFixedSuffixScopedKey(storedKey, "cached_favorites_", scopes) ||
        matchesFixedSuffixScopedKey(storedKey, "avatar_hover_z_", scopes) ||
        matchesFixedSuffixScopedKey(storedKey, Prefs.KEY_MULTI_HUD_STATE_PREFIX, scopes) ||
        matchesFixedSuffixScopedKey(storedKey, Prefs.KEY_HUD_TAP_MACROS_PREFIX, scopes) ||
        matchesFixedSuffixScopedKey(storedKey, Prefs.KEY_ROLEPLAY_PERSONAS_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, "ao_profile_", scopes) ||
        matchesAccountScopedKey(storedKey, "asset_blacklist_v1_", scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_MEDIA_FILTER_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_OUTFIT_PINNED_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_PROTECTED_FOLDERS_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_VIP_FRIENDS_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_LAST_LOGOFF_EPOCH_SEC_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_CONTACT_SETS_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_RECENT_PEOPLE_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_OUTFIT_METADATA_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_FAVORITES_ORDER_V1_PREFIX, scopes) ||
        matchesAccountScopedKey(storedKey, Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX, scopes) ||
        scopes.any { scope ->
            storedKey == "recent_teleports_$scope" ||
                storedKey == "avatar_overrides_v2_$scope" ||
                storedKey == "${Prefs.KEY_CONTACTS_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_RLVA_TRUST_POLICY_V1_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_LOVENSE_TRUSTED_OWNERS_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_CHAT_TRANSLATION_AUTO_THREADS_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_UI_SOUND_CUSTOM_UUIDS_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_CHAT_AI_OPTOUT_THREADS_V1_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_GROUP_CHAT_MUTE_RULES_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_GROUP_NOTIFICATION_RULES_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_AUTOMATION_CUSTOM_ROUTINES_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_AUTOMATION_RULES_V2_PREFIX}$scope" ||
                storedKey == "${Prefs.KEY_PARCEL_VENUE_PROFILES_V1_PREFIX}$scope"
        }
}

fun Prefs.removeCustomGrid(key: String): List<Grid> {
    val rawTrimmed = key.trim()
    val cleanKey = rawTrimmed.lowercase(Locale.US)
    if (cleanKey.isEmpty()) return loadCustomGrids()
    return synchronized(blobMigrationLock) {
        val existing = loadCustomGrids()
        val removed = existing.firstOrNull { it.key.trim().lowercase(Locale.US) == cleanKey }
        val updated = existing.filterNot { it.key.trim().lowercase(Locale.US) == cleanKey }
        val gridScope = if (removed != null) GridCacheKey.fromGrid(removed) else GridCacheKey.fromIdentity(cleanKey)
        val gridScopeInUse = updated.any { GridCacheKey.fromGrid(it) == gridScope } ||
            Grid.ALL.any { GridCacheKey.fromGrid(it) == gridScope }
        val scopes = buildSet {
            if (!gridScopeInUse) {
                add(gridScope)
            }
            val keyScope = GridCacheKey.fromIdentity(cleanKey)
            if (!gridScopeInUse || keyScope != gridScope) {
                add(keyScope)
            }
            val legacyKeyScope = ChatLogStore.sanitizeKey(cleanKey)
            if (!gridScopeInUse || legacyKeyScope != gridScope) {
                add(legacyKeyScope)
            }
        }
        val mfaPrefixes = buildSet {
            if (!gridScopeInUse || cleanKey != gridScope) {
                add(AccountKey.mfaCustomPrefix(cleanKey))
            }
            if (!gridScopeInUse) {
                add(AccountKey.mfaCustomPrefix(gridScope))
            }
        }
        val pwdPrefixes = buildSet {
            if (!gridScopeInUse || cleanKey != gridScope) {
                add(AccountKey.passwordCustomPrefix(cleanKey))
            }
            if (!gridScopeInUse) {
                add(AccountKey.passwordCustomPrefix(gridScope))
            }
        }
        val tosExactKeys = buildSet {
            if (!gridScopeInUse || cleanKey != gridScope) {
                add("tos_accepted_$cleanKey")
                if (rawTrimmed.isNotEmpty()) add("tos_accepted_$rawTrimmed")
            }
            if (!gridScopeInUse) {
                add("tos_accepted_$gridScope")
            }
        }
        val matchingKeys = sp.all.keys.filter { storedKey ->
            mfaPrefixes.any { storedKey.startsWith(it) } ||
                pwdPrefixes.any { storedKey.startsWith(it) } ||
                tosExactKeys.any { storedKey.equals(it, ignoreCase = true) } ||
                matchesScopedGridPrefKey(storedKey, scopes)
        }
        if (blobStore.isFileBacked && scopes.isNotEmpty()) {
            val _ = blobStore.deleteByGridScopes(scopes)
        }
        val currentSavedAccounts = loadSavedAccounts()
        val filteredSavedAccounts = currentSavedAccounts.filterNot { profile ->
            val profileGrid = profile.gridKey.trim().lowercase(Locale.US)
            if (gridScopeInUse) {
                profileGrid == cleanKey && cleanKey != gridScope
            } else {
                profileGrid == cleanKey || canonicalGridCacheKey(profileGrid, existing) == gridScope
            }
        }
        val savedAccountsChanged = filteredSavedAccounts.size != currentSavedAccounts.size
        val resetGrid = gridKey.trim().lowercase(Locale.US) == cleanKey && (!gridScopeInUse || cleanKey != gridScope)
        editPrefs {
            putString("custom_grids", Grid.encodeCustomList(updated))
            if (savedAccountsChanged) {
                putString("saved_account_profiles", SavedAccountCodec.encode(filteredSavedAccounts))
            }
            for (storedKey in matchingKeys) {
                remove(storedKey)
            }
            if (resetGrid) {
                putString("grid", Grid.AGNI.key)
            }
        }
        if (resetGrid || (!gridScopeInUse && activeGridCacheKey == gridScope)) {
            activeGridCacheKey = GridCacheKey.fromGrid(Grid.AGNI)
        }
        updated
    }
}

fun Prefs.loadContacts(gridScope: String = activeGridCacheKey): List<Contact> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CONTACTS_V2_PREFIX}$scope"
    if (blobStore.isFileBacked) {
        val stored = blobStore.read(PrefsBlobNamespace.CONTACTS, scope)
        if (stored != null) {
            if (sp.contains(canonicalKey)) {
                editPrefs { remove(canonicalKey) }
            }
            return Contacts.decode(stored)
        }
        if (sp.contains(canonicalKey)) {
            val raw = sp.getString(canonicalKey, null)
            if (raw != null && blobStore.write(PrefsBlobNamespace.CONTACTS, scope, raw)) {
                editPrefs { remove(canonicalKey) }
            }
            return Contacts.decode(raw)
        }
        if (sp.contains(Prefs.KEY_CONTACTS_LEGACY)) {
            val decoded = Contacts.decode(sp.getString(Prefs.KEY_CONTACTS_LEGACY, null))
            val wroteOrEmpty = decoded.isEmpty() ||
                blobStore.write(PrefsBlobNamespace.CONTACTS, scope, Contacts.encode(decoded))
            if (wroteOrEmpty) {
                editPrefs { remove(Prefs.KEY_CONTACTS_LEGACY) }
            }
            return decoded
        }
        return emptyList()
    }
    if (sp.contains(canonicalKey)) {
        return Contacts.decode(sp.getString(canonicalKey, null))
    }
    if (sp.contains(Prefs.KEY_CONTACTS_LEGACY)) {
        val decoded = Contacts.decode(sp.getString(Prefs.KEY_CONTACTS_LEGACY, null))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, Contacts.encode(decoded))
            }
            remove(Prefs.KEY_CONTACTS_LEGACY)
        }
        return decoded
    }
    return emptyList()
}

fun Prefs.saveContacts(
    list: List<Contact>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_CONTACTS_V2_PREFIX}$scope"
    val encoded = Contacts.encode(list)
    if (blobStore.isFileBacked) {
        if (blobStore.write(PrefsBlobNamespace.CONTACTS, scope, encoded)) {
            if (sp.contains(canonicalKey) || sp.contains(Prefs.KEY_CONTACTS_LEGACY)) {
                editPrefs {
                    remove(canonicalKey)
                    remove(Prefs.KEY_CONTACTS_LEGACY)
                }
            }
        }
        return
    }
    editPrefs {
        putString(canonicalKey, encoded)
        if (sp.contains(Prefs.KEY_CONTACTS_LEGACY)) {
            remove(Prefs.KEY_CONTACTS_LEGACY)
        }
    }
}

/** Firestorm-compatible RLVa protocol support scoped to [accountScope] — strictly OFF by default. */
fun Prefs.rlvaEnabledForAccount(accountScope: String): Boolean = readAccountScopedBoolean(
    prefix = Prefs.KEY_RLVA_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_RLVA_ENABLED_LEGACY,
    accountScope = accountScope,
    defaultValue = false,
)

fun Prefs.setRlvaEnabledForAccount(accountScope: String, enabled: Boolean) = writeAccountScopedBoolean(
    prefix = Prefs.KEY_RLVA_ENABLED_V1_PREFIX,
    legacyKey = Prefs.KEY_RLVA_ENABLED_LEGACY,
    accountScope = accountScope,
    value = enabled,
)

/** Firestorm-compatible RLVa protocol support — strictly OFF by default. */
var Prefs.rlvaEnabled: Boolean
    get() = rlvaEnabledForAccount(defaultAccountScope())
    set(v) = setRlvaEnabledForAccount(defaultAccountScope(), v)

/** Policy controlling which object owners may issue RLVa `@commands`, scoped to [accountScope]. */
fun Prefs.rlvaOwnerVerificationModeForAccount(accountScope: String): RlvaOwnerVerificationMode = RlvaOwnerVerificationMode.fromKey(
    readAccountScopedString(
        prefix = Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX,
        legacyKey = Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_LEGACY,
        accountScope = accountScope,
        defaultValue = null,
    ),
)

fun Prefs.setRlvaOwnerVerificationModeForAccount(accountScope: String, mode: RlvaOwnerVerificationMode) = writeAccountScopedString(
    prefix = Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX,
    legacyKey = Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_LEGACY,
    accountScope = accountScope,
    value = mode.name,
)

/** Policy controlling which object owners may issue RLVa `@commands` (defaults to [RlvaOwnerVerificationMode.OWNER_ONLY]). */
var Prefs.rlvaOwnerVerificationMode: RlvaOwnerVerificationMode
    get() = rlvaOwnerVerificationModeForAccount(defaultAccountScope())
    set(v) = setRlvaOwnerVerificationModeForAccount(defaultAccountScope(), v)

/**
 * Loads RLVa trusted owner UUIDs scoped to [accountScope], performing a one-time lazy migration
 * from legacy grid-scoped (`rlva_trusted_owners_v2_<gridScope>`) or global (`rlva_trusted_owners`)
 * keys into the first active account.
 */
fun Prefs.loadRlvaTrustedOwnersForAccount(
    accountScope: String,
    legacyGridScope: String? = activeGridCacheKey,
): Set<UUID> {
    val canonicalKey = accountScopedStorageKey(Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX, accountScope)
    if (sp.contains(canonicalKey)) {
        return decodeRlvaTrustedOwners(sp.getString(canonicalKey, null))
    }
    val legacyGridKey = legacyGridScope?.takeIf { it.isNotBlank() }?.let {
        "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}${resolveGridScope(it)}"
    }
    if (legacyGridKey != null && sp.contains(legacyGridKey)) {
        val decoded = decodeRlvaTrustedOwners(sp.getString(legacyGridKey, null))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, encodeRlvaTrustedOwners(decoded))
            }
            remove(legacyGridKey)
            if (sp.contains(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)) {
                remove(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)
            }
        }
        return decoded
    }
    if (sp.contains(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)) {
        val decoded = decodeRlvaTrustedOwners(sp.getString(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY, null))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, encodeRlvaTrustedOwners(decoded))
            }
            remove(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)
        }
        return decoded
    }
    return emptySet()
}

/** Saves RLVa trusted owner UUIDs scoped to [accountScope]. */
fun Prefs.saveRlvaTrustedOwnersForAccount(
    accountScope: String,
    owners: Set<UUID>,
    legacyGridScope: String? = activeGridCacheKey,
) {
    val canonicalKey = accountScopedStorageKey(Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX, accountScope)
    val legacyGridKey = legacyGridScope?.takeIf { it.isNotBlank() }?.let {
        "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}${resolveGridScope(it)}"
    }
    val encoded = encodeRlvaTrustedOwners(owners)
    editPrefs {
        putString(canonicalKey, encoded)
        if (legacyGridKey != null && sp.contains(legacyGridKey)) {
            remove(legacyGridKey)
        }
        if (sp.contains(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)) {
            remove(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)
        }
    }
}

/** Resets RLVa settings for [accountScope] back to safe defaults (RLVa OFF, OWNER_ONLY, no trusted owners). */
fun Prefs.resetRlvaSettingsForAccount(accountScope: String) {
    val safeScope = ChatLogStore.sanitizeKey(accountScope)
    editPrefs {
        remove("${Prefs.KEY_RLVA_ENABLED_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_RLVA_OWNER_VERIFICATION_MODE_V1_PREFIX}$safeScope")
        remove("${Prefs.KEY_RLVA_TRUSTED_OWNERS_V3_PREFIX}$safeScope")
    }
}

fun Prefs.loadRlvaTrustedOwners(gridScope: String = activeGridCacheKey): Set<UUID> {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}$scope"
    if (sp.contains(canonicalKey)) {
        return decodeRlvaTrustedOwners(sp.getString(canonicalKey, null))
    }
    if (sp.contains(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)) {
        val decoded = decodeRlvaTrustedOwners(sp.getString(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY, null))
        editPrefs {
            if (decoded.isNotEmpty()) {
                putString(canonicalKey, encodeRlvaTrustedOwners(decoded))
            }
            remove(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)
        }
        return decoded
    }
    return emptySet()
}

fun Prefs.saveRlvaTrustedOwners(
    owners: Set<UUID>,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_RLVA_TRUSTED_OWNERS_V2_PREFIX}$scope"
    val encoded = encodeRlvaTrustedOwners(owners)
    editPrefs {
        putString(canonicalKey, encoded)
        if (sp.contains(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)) {
            remove(Prefs.KEY_RLVA_TRUSTED_OWNERS_LEGACY)
        }
    }
}

private fun Prefs.decodeRlvaTrustedOwners(raw: String?): Set<UUID> {
    val text = raw.orEmpty()
    if (text.isBlank()) return emptySet()
    return text.split(',')
        .mapNotNull { token -> runCatching { UUID.fromString(token.trim()) }.getOrNull() }
        .filterTo(LinkedHashSet()) { it != RlvaEngine.NULL_UUID }
}

private fun Prefs.encodeRlvaTrustedOwners(owners: Set<UUID>): String = owners
    .filter { it != RlvaEngine.NULL_UUID }
    .map { it.toString() }
    .sorted()
    .joinToString(",")

/**
 * Load the grid-scoped [RlvaTrustPolicy], migrating cleanly from [rlvaOwnerVerificationMode]
 * when no policy key has been saved yet for [gridScope].
 */
fun Prefs.loadRlvaTrustPolicy(gridScope: String = activeGridCacheKey): RlvaTrustPolicy {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_RLVA_TRUST_POLICY_V1_PREFIX}$scope"
    if (!sp.contains(canonicalKey)) {
        return RlvaTrustPolicy.fromLegacyOwnerMode(rlvaOwnerVerificationMode)
    }
    return decodeRlvaTrustPolicy(sp.getString(canonicalKey, null))
}

/** Persist [policy] scoped to [gridScope]. */
fun Prefs.saveRlvaTrustPolicy(
    policy: RlvaTrustPolicy,
    gridScope: String = activeGridCacheKey,
) {
    val scope = resolveGridScope(gridScope)
    val canonicalKey = "${Prefs.KEY_RLVA_TRUST_POLICY_V1_PREFIX}$scope"
    editPrefs {
        putString(canonicalKey, encodeRlvaTrustPolicy(policy))
    }
}

private fun Prefs.decodeRlvaTrustPolicy(raw: String?): RlvaTrustPolicy {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) {
        return RlvaTrustPolicy.fromLegacyOwnerMode(rlvaOwnerVerificationMode)
    }
    val parts = text.split('|', limit = 3)
    val preset = RlvaTrustPreset.fromKey(parts.getOrNull(0))
    if (parts.size < 3) {
        return RlvaTrustPolicy.forPreset(preset)
    }
    val allowNonOwner = preset == RlvaTrustPreset.FURNITURE_SAFE && (parts[1].trim() == "1" || parts[1].trim().equals("true", ignoreCase = true))
    val categoriesPart = parts[2].trim()
    val categories = if (categoriesPart.isEmpty()) {
        emptySet()
    } else {
        categoriesPart.split(',')
            .mapNotNull { RlvaCommandCategory.fromKey(it) }
            .toSet()
    }
    return RlvaTrustPolicy(
        preset = preset,
        allowedCategories = categories,
        allowNonOwnerSafeCategories = allowNonOwner,
    )
}

private fun Prefs.encodeRlvaTrustPolicy(policy: RlvaTrustPolicy): String {
    val allowFlag = if (policy.allowNonOwnerSafeCategories) "1" else "0"
    val categories = policy.allowedCategories.map { it.name }.sorted().joinToString(",")
    return "${policy.preset.name}|$allowFlag|$categories"
}
