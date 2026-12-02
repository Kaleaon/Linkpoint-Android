package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.util.UUID
import kotlinx.coroutines.launch

private enum class ProfileTab(val label: String) {
    ABOUT("About"),
    PICKS("Picks"),
    CLASSIFIEDS("Classifieds"),
    NOTES("Notes"),
}

@Composable
fun ProfileExtrasDialog(
    host: ViewerHost,
    id: UUID,
    name: String,
    loadingLabel: String = stringResource(R.string.loading_profile),
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val isOwnProfile = id == host.session.selfId
    var tab by remember(id) { mutableStateOf(ProfileTab.ABOUT) }

    var profile by remember(id) { mutableStateOf<AvatarProfile?>(null) }
    var profileLoading by remember(id) { mutableStateOf(true) }
    var profileFailed by remember(id) { mutableStateOf(false) }

    var editingBio by remember(id) { mutableStateOf(false) }
    var editAbout by remember(id) { mutableStateOf("") }
    var editUrl by remember(id) { mutableStateOf("") }
    var editImageId by remember(id) { mutableStateOf("") }

    var picks by remember(id) { mutableStateOf<List<AvatarPickSummary>>(emptyList()) }
    var picksLoaded by remember(id) { mutableStateOf(false) }
    var picksLoading by remember(id) { mutableStateOf(false) }
    var selectedPick by remember(id) { mutableStateOf<AvatarPickDetail?>(null) }
    var pickDetailLoading by remember(id) { mutableStateOf(false) }
    var showAddPick by remember(id) { mutableStateOf(false) }
    var newPickName by remember(id) { mutableStateOf("") }
    var newPickDesc by remember(id) { mutableStateOf("") }

    var classifieds by remember(id) { mutableStateOf<List<AvatarClassifiedSummary>>(emptyList()) }
    var classifiedsLoaded by remember(id) { mutableStateOf(false) }
    var classifiedsLoading by remember(id) { mutableStateOf(false) }
    var selectedClassified by remember(id) { mutableStateOf<AvatarClassifiedDetail?>(null) }
    var classifiedDetailLoading by remember(id) { mutableStateOf(false) }
    var showAddClassified by remember(id) { mutableStateOf(false) }
    var newAdName by remember(id) { mutableStateOf("") }
    var newAdDesc by remember(id) { mutableStateOf("") }

    var notes by remember(id) { mutableStateOf("") }
    var notesLoaded by remember(id) { mutableStateOf(false) }
    var notesLoading by remember(id) { mutableStateOf(false) }
    var statusText by remember(id) { mutableStateOf<String?>(null) }

    LaunchedEffect(id) {
        profileLoading = true
        profileFailed = false
        val loaded = runCatching { host.session.requestProfile(id) }.getOrNull()
        profile = loaded
        if (loaded != null) {
            editAbout = loaded.about
            editUrl = loaded.profileUrl
            editImageId = loaded.imageId?.toString().orEmpty()
        } else {
            profileFailed = true
        }
        profileLoading = false
    }

    LaunchedEffect(id, tab) {
        when (tab) {
            ProfileTab.PICKS -> if (!picksLoaded) {
                picksLoading = true
                picks = runCatching { host.session.requestAvatarPicks(id) }.getOrDefault(emptyList())
                picksLoaded = true
                picksLoading = false
            }
            ProfileTab.CLASSIFIEDS -> if (!classifiedsLoaded) {
                classifiedsLoading = true
                classifieds = runCatching { host.session.requestAvatarClassifieds(id) }.getOrDefault(emptyList())
                classifiedsLoaded = true
                classifiedsLoading = false
            }
            ProfileTab.NOTES -> if (!notesLoaded) {
                notesLoading = true
                notes = runCatching { host.session.requestAvatarNotes(id) }.getOrNull().orEmpty()
                notesLoaded = true
                notesLoading = false
            }
            ProfileTab.ABOUT -> Unit
        }
    }

    DisposableEffect(Unit) {
        onDispose { host.worldInput.textInputFocused = false }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("profile_dialog"),
        title = {
            Column {
                Text(name, fontWeight = FontWeight.SemiBold)
                if (isOwnProfile) {
                    Text("Your Resident Profile", style = MaterialTheme.typography.labelSmall, color = cs.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedHudChip(
                        label = ProfileTab.ABOUT.label,
                        icon = Icons.Filled.Person,
                        active = tab == ProfileTab.ABOUT,
                        onClick = { tab = ProfileTab.ABOUT },
                        modifier = Modifier.testTag("profile_tab_about"),
                    )
                    ThemedHudChip(
                        label = ProfileTab.PICKS.label,
                        icon = Icons.Filled.Star,
                        active = tab == ProfileTab.PICKS,
                        onClick = { tab = ProfileTab.PICKS },
                        modifier = Modifier.testTag("profile_tab_picks"),
                    )
                    ThemedHudChip(
                        label = ProfileTab.CLASSIFIEDS.label,
                        icon = Icons.Filled.Campaign,
                        active = tab == ProfileTab.CLASSIFIEDS,
                        onClick = { tab = ProfileTab.CLASSIFIEDS },
                        modifier = Modifier.testTag("profile_tab_classifieds"),
                    )
                    ThemedHudChip(
                        label = ProfileTab.NOTES.label,
                        icon = Icons.Filled.EditNote,
                        active = tab == ProfileTab.NOTES,
                        onClick = { tab = ProfileTab.NOTES },
                        modifier = Modifier.testTag("profile_tab_notes"),
                    )
                }

                statusText?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = cs.primary)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (tab) {
                        ProfileTab.ABOUT -> {
                            val p = profile
                            when {
                                profileLoading -> LinkpointLoadingState(
                                    modifier = Modifier.fillMaxWidth(),
                                    layout = LinkpointLoadingLayout.Block,
                                    label = loadingLabel,
                                )
                                profileFailed && !isOwnProfile -> Text(
                                    text = stringResource(R.string.profile_load_failed),
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                                else -> {
                                    if (p != null) {
                                        if (p.bornOn.isNotBlank()) {
                                            Text("Born: ${p.bornOn}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                        }
                                        p.partnerId?.let { pid ->
                                            val pName = host.session.knownName(pid) ?: pid.toString()
                                            Text("Partner: $pName", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                                        }
                                        p.imageId?.let { img ->
                                            Text("Profile Image UUID: $img", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                        }
                                    }
                                    if (!editingBio) {
                                        Text(
                                            text = p?.about?.ifBlank { "No profile biography." } ?: "No profile biography.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                        )
                                        p?.profileUrl?.takeIf { it.isNotBlank() }?.let { url ->
                                            Text("Web: $url", style = MaterialTheme.typography.labelSmall, color = cs.primary)
                                        }
                                        if (isOwnProfile) {
                                            OutlinedButton(
                                                onClick = { editingBio = true },
                                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("profile_edit_own_btn"),
                                            ) {
                                                Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Edit Own Profile")
                                            }
                                        }
                                    } else {
                                        OutlinedTextField(
                                            value = editAbout,
                                            onValueChange = { editAbout = it.take(511) },
                                            label = { Text("About Bio") },
                                            minLines = 3,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                                                .testTag("profile_bio_input"),
                                        )
                                        OutlinedTextField(
                                            value = editUrl,
                                            onValueChange = { editUrl = it.take(254) },
                                            label = { Text("Web URL") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                        )
                                        OutlinedTextField(
                                            value = editImageId,
                                            onValueChange = { editImageId = it.trim() },
                                            label = { Text("Profile Texture UUID (optional)") },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    val parsedImg = runCatching { UUID.fromString(editImageId) }.getOrNull()
                                                    host.session.updateOwnProfile(editAbout, editUrl, parsedImg)
                                                    profile = (p ?: AvatarProfile(id, "", "", null, "", 0L)).copy(
                                                        about = editAbout,
                                                        profileUrl = editUrl,
                                                        imageId = parsedImg,
                                                    )
                                                    editingBio = false
                                                    statusText = "Profile saved to grid."
                                                },
                                                modifier = Modifier.weight(1f).testTag("profile_save_own_btn"),
                                            ) { Text("Save Profile") }
                                            TextButton(onClick = { editingBio = false }) { Text("Cancel") }
                                        }
                                    }
                                }
                            }
                        }

                        ProfileTab.PICKS -> {
                            if (isOwnProfile) {
                                OutlinedButton(
                                    onClick = { showAddPick = !showAddPick },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("profile_add_pick_toggle"),
                                ) {
                                    Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (showAddPick) "Hide Pick Form" else "Add Pick at Current Location")
                                }
                                if (showAddPick) {
                                    OutlinedTextField(
                                        value = newPickName,
                                        onValueChange = { newPickName = it.take(63) },
                                        label = { Text("Pick Title") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                    )
                                    OutlinedTextField(
                                        value = newPickDesc,
                                        onValueChange = { newPickDesc = it.take(512) },
                                        label = { Text("Description") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth().onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                    )
                                    Button(
                                        onClick = {
                                            val createdId = host.session.savePick(newPickName, newPickDesc)
                                            picks = picks + AvatarPickSummary(createdId, newPickName.ifBlank { "My Pick" })
                                            newPickName = ""; newPickDesc = ""; showAddPick = false
                                            statusText = "Saved pick at current location."
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("profile_save_pick_btn"),
                                    ) { Text("Save Pick") }
                                }
                            }

                            when {
                                picksLoading -> LinkpointLoadingState(
                                    modifier = Modifier.fillMaxWidth(),
                                    layout = LinkpointLoadingLayout.Block,
                                    label = "Loading picks…",
                                )
                                picks.isEmpty() -> Text("No picks listed.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                else -> {
                                    for (pk in picks) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = if (selectedPick?.pickId == pk.pickId) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
                                            border = BorderStroke(1.dp, cs.outlineVariant),
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                scope.launch {
                                                    pickDetailLoading = true
                                                    selectedPick = runCatching { host.session.requestPickDetail(id, pk.pickId) }.getOrNull()
                                                    pickDetailLoading = false
                                                }
                                            },
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(pk.name.ifBlank { "Untitled Pick" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                                if (isOwnProfile) {
                                                    IconButton(onClick = {
                                                        host.session.deletePick(pk.pickId)
                                                        picks = picks.filterNot { it.pickId == pk.pickId }
                                                        if (selectedPick?.pickId == pk.pickId) selectedPick = null
                                                    }) { Icon(Icons.Filled.Delete, contentDescription = "Delete pick") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (pickDetailLoading) {
                                LinkpointLoadingState(layout = LinkpointLoadingLayout.Inline, label = "Loading pick details…")
                            }
                            selectedPick?.let { d ->
                                HorizontalDivider()
                                ThemedSectionTitle(d.name)
                                Text(d.description.ifBlank { "(No description)" }, style = MaterialTheme.typography.bodySmall)
                                if (d.simName.isNotBlank()) {
                                    val lx = ((d.posGlobalX % 256.0) + 256.0) % 256.0
                                    val ly = ((d.posGlobalY % 256.0) + 256.0) % 256.0
                                    Text("${d.simName} (${lx.toInt()}, ${ly.toInt()}, ${d.posGlobalZ.toInt()})", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            scope.launch {
                                                runCatching { host.session.teleport(d.simName, lx.toFloat(), ly.toFloat(), d.posGlobalZ.toFloat()) }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("profile_pick_teleport"),
                                    ) {
                                        Icon(Icons.Filled.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Teleport to Pick")
                                    }
                                }
                            }
                        }

                        ProfileTab.CLASSIFIEDS -> {
                            if (isOwnProfile) {
                                OutlinedButton(
                                    onClick = { showAddClassified = !showAddClassified },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("profile_add_classified_toggle"),
                                ) {
                                    Text(if (showAddClassified) "Hide Ad Form" else "Create Classified Ad (L$50)")
                                }
                                if (showAddClassified) {
                                    OutlinedTextField(
                                        value = newAdName,
                                        onValueChange = { newAdName = it.take(63) },
                                        label = { Text("Listing Title") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth().onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                    )
                                    OutlinedTextField(
                                        value = newAdDesc,
                                        onValueChange = { newAdDesc = it.take(512) },
                                        label = { Text("Description") },
                                        minLines = 2,
                                        modifier = Modifier.fillMaxWidth().onFocusChanged { host.worldInput.textInputFocused = it.isFocused },
                                    )
                                    Button(
                                        onClick = {
                                            val cid = host.session.saveClassified(newAdName, newAdDesc)
                                            classifieds = classifieds + AvatarClassifiedSummary(cid, newAdName.ifBlank { "Classified Ad" })
                                            newAdName = ""; newAdDesc = ""; showAddClassified = false
                                            statusText = "Published classified listing."
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("profile_save_classified_btn"),
                                    ) { Text("Publish Classified") }
                                }
                            }

                            when {
                                classifiedsLoading -> LinkpointLoadingState(
                                    modifier = Modifier.fillMaxWidth(),
                                    layout = LinkpointLoadingLayout.Block,
                                    label = "Loading classifieds…",
                                )
                                classifieds.isEmpty() -> Text("No classifieds listed.", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                else -> {
                                    for (ad in classifieds) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = if (selectedClassified?.classifiedId == ad.classifiedId) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
                                            border = BorderStroke(1.dp, cs.outlineVariant),
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                scope.launch {
                                                    classifiedDetailLoading = true
                                                    selectedClassified = runCatching { host.session.requestClassifiedDetail(ad.classifiedId) }.getOrNull()
                                                    classifiedDetailLoading = false
                                                }
                                            },
                                        ) {
                                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(ad.name.ifBlank { "Untitled Ad" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                                if (isOwnProfile) {
                                                    IconButton(onClick = {
                                                        host.session.deleteClassified(ad.classifiedId)
                                                        classifieds = classifieds.filterNot { it.classifiedId == ad.classifiedId }
                                                        if (selectedClassified?.classifiedId == ad.classifiedId) selectedClassified = null
                                                    }) { Icon(Icons.Filled.Delete, contentDescription = "Delete classified") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (classifiedDetailLoading) {
                                LinkpointLoadingState(layout = LinkpointLoadingLayout.Inline, label = "Loading listing details…")
                            }
                            selectedClassified?.let { d ->
                                HorizontalDivider()
                                ThemedSectionTitle(d.name)
                                Text(d.description.ifBlank { "(No description)" }, style = MaterialTheme.typography.bodySmall)
                                Text("Fee: L$${d.priceForListing} · Parcel: ${d.parcelName.ifBlank { "—" }}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                                if (d.simName.isNotBlank()) {
                                    val lx = ((d.posGlobalX % 256.0) + 256.0) % 256.0
                                    val ly = ((d.posGlobalY % 256.0) + 256.0) % 256.0
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            scope.launch {
                                                runCatching { host.session.teleport(d.simName, lx.toFloat(), ly.toFloat(), d.posGlobalZ.toFloat()) }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) { Text("Teleport to ${d.simName}") }
                                }
                            }
                        }

                        ProfileTab.NOTES -> {
                            if (notesLoading) {
                                LinkpointLoadingState(
                                    modifier = Modifier.fillMaxWidth(),
                                    layout = LinkpointLoadingLayout.Block,
                                    label = "Loading private notes…",
                                )
                            } else {
                                OutlinedTextField(
                                    value = notes,
                                    onValueChange = { notes = it.take(1023) },
                                    label = { Text("Private Grid Notes") },
                                    minLines = 4,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                                        .testTag("profile_notes_input"),
                                )
                                Button(
                                    onClick = {
                                        host.session.updateAvatarNotes(id, notes)
                                        statusText = "Saved notes to grid."
                                    },
                                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("profile_save_notes_btn"),
                                ) { Text("Save Notes") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("profile_close_btn")) {
                Text("Close")
            }
        },
    )
}
