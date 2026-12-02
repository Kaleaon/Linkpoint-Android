package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.linkpoint.core.ViewerIdentity
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.*
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import app.linkpoint.viewer.update.UpdateSettingsRow
import app.linkpoint.viewer.xr.OpenXrSessionManager
import java.io.File
import java.time.*
import java.time.format.DateTimeParseException

private enum class MoreScreen(val label: String) {
    GRID_SEARCH("Grid search"),
    OUTFITS("Outfits, wear & shape"),
    INVENTORY("Inventory"),
    ASSET_UPLOAD("Upload mesh, sound & anim"),
    GESTURES("Gestures"),
    AREA_SEARCH("Area search"),
    CONTROLS("Controls & keybindings"),
    GROUPS("Groups"),
    PARCEL("Land & parcel admin"),
    SOUND("Sound, voice & media"),
    OBJECTS("Nearby objects"),
    BLOCKED("Blocked & muted"),
    CONTACTS("Contacts"),
    CALENDAR("Calendar event (.ics)"),
    SETTINGS("Settings & appearance"),
    DIAGNOSTICS("Diagnostics & bug reports"),
}

@Composable
fun MoreScreen(host: ViewerHost) {
    var screen by rememberSaveable { mutableStateOf<MoreScreen?>(null) }
    val s = screen
    BackHandler(enabled = s != null) { screen = null }
    if (s == null) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(MoreScreen.entries.toList()) { m ->
                ListItem(
                    headlineContent = { Text(m.label) },
                    modifier = Modifier
                        .clickable { screen = m }
                        .testTag("more_item_${m.name.lowercase()}"),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { screen = null },
                modifier = Modifier.testTag("more_back_button"),
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(s.label, style = MaterialTheme.typography.titleMedium)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when (s) {
            MoreScreen.GRID_SEARCH -> GridSearchScreen(host)
            MoreScreen.OUTFITS -> OutfitsAppearanceScreen(host)
            MoreScreen.INVENTORY -> InventoryScreen(host)
            MoreScreen.ASSET_UPLOAD -> AssetUploadScreen(host)
            MoreScreen.GESTURES -> GesturesScreen(host)
            MoreScreen.AREA_SEARCH -> Box(Modifier.fillMaxSize().padding(12.dp)) { AreaSearchPanel(host = host) }
            MoreScreen.CONTROLS -> ControlsSettingsScreen(host)
            MoreScreen.GROUPS -> GroupsScreen(host)
            MoreScreen.PARCEL -> ParcelAdminScreen(host)
            MoreScreen.SOUND -> SoundScreen(host)
            MoreScreen.OBJECTS -> ObjectsScreen(host)
            MoreScreen.BLOCKED -> BlockedListScreen(host)
            MoreScreen.CONTACTS -> ContactsScreen(host)
            MoreScreen.CALENDAR -> CalendarScreen()
            MoreScreen.SETTINGS -> SettingsScreen(
                host,
                onOpenControls = { screen = MoreScreen.CONTROLS },
                onOpenBugReports = { screen = MoreScreen.DIAGNOSTICS },
            )
            MoreScreen.DIAGNOSTICS -> DiagnosticsScreen(host)
        }
    }
}

@Composable
private fun ContactsScreen(host: ViewerHost) {
    val contacts by host.contacts.collectAsState()
    var editing by remember { mutableStateOf<Contact?>(null) }
    val ctx = LocalContext.current
    if (contacts.isEmpty()) { Empty("Save friends from the People tab to keep them here."); return }
    val e = editing
    if (e != null) { ContactEditor(e, onSave = { host.saveContact(it); editing = null }, onCancel = { editing = null }); return }
    LazyColumn(Modifier.fillMaxSize()) {
        items(contacts.sortedBy { it.name.lowercase() }, key = { it.id }) { c ->
            ListItem(
                headlineContent = { Text(c.name) },
                supportingContent = { Text(listOf(c.note.takeIf { it.isNotBlank() }, c.links.joinToString(", ") { it.label }.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ").ifBlank { "No note or links" }, maxLines = 2) },
                trailingContent = { IconButton({ host.deleteContact(c.id) }) { Icon(Icons.Filled.Delete, "Delete") } },
                modifier = Modifier.clickable { editing = c },
            )
            Row(Modifier.padding(start = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in c.links.filter { it.url != null }) AssistChip(onClick = {
                    // Only validated http(s) links are ever stored, so this cannot open anything else.
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(l.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, label = { Text(l.label) })
            }
        }
    }
}

@Composable
private fun ContactEditor(c: Contact, onSave: (Contact) -> Unit, onCancel: () -> Unit) {
    var note by remember { mutableStateOf(c.note) }
    var links by remember { mutableStateOf(c.links) }
    var service by remember { mutableStateOf(LinkService.TELEGRAM) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(c.name, style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(note, { note = it.take(Contacts.MAX_NOTE) }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
        Text("Links", style = MaterialTheme.typography.labelLarge)
        for (l in links) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${l.service.name.lowercase()}: ${l.label}", Modifier.weight(1f))
            TextButton({ links = links - l }) { Text("Remove") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in LinkService.entries) FilterChip(service == s, { service = s }, label = { Text(s.name.lowercase()) })
        }
        OutlinedTextField(input, { input = it; error = null }, label = { Text("Username, id or address") }, singleLine = true, isError = error != null, supportingText = { error?.let { Text(it) } }, modifier = Modifier.fillMaxWidth())
        OutlinedButton({
            when (val r = Contacts.normalizeLink(service, input)) {
                is LinkResult.Ok -> { links = links.filter { it.service != service } + r.link; input = "" }
                is LinkResult.Error -> error = r.message
            }
        }) { Text("Add link") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ onSave(c.copy(note = note, links = links, updatedAt = System.currentTimeMillis())) }) { Text("Save") }
            TextButton(onCancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun CalendarScreen() {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf("") }
    var where by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var start by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("60") }
    var error by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Turn an event you read in a group notice into a calendar file for any calendar app.", style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(start, { start = it; error = null }, label = { Text("Start (local, e.g. 2026-11-05 19:30)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) }, label = { Text("Length in minutes") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(where, { where = it }, label = { Text("Where (region / SLurl)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(details, { details = it }, label = { Text("Details") }, modifier = Modifier.fillMaxWidth())
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(enabled = title.isNotBlank() && start.isNotBlank(), onClick = {
            try {
                val startAt = LocalDateTime.parse(start.trim().replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant()
                val len = minutes.toLongOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("Enter a length in minutes.")
                val ics = Ics.build(IcsEvent(java.util.UUID.randomUUID().toString() + "@linkpoint", title.trim(), startAt, startAt.plusSeconds(len * 60), details.ifBlank { null }, where.ifBlank { null }, reminders = listOf(15)))
                shareCalendarIcs(ctx, Ics.fileName(title), ics)
            } catch (e: DateTimeParseException) { error = "Use the form 2026-11-05 19:30."
            } catch (e: IllegalArgumentException) { error = e.message }
        }) { Text("Create and share .ics") }
    }
}

internal fun shareCalendarIcs(ctx: Context, name: String, ics: String) {
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, name).apply { writeText(ics) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/calendar").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Save event").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
internal fun SettingsScreen(
    host: ViewerHost,
    onOpenControls: () -> Unit = {},
    onOpenBugReports: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val currentPalette by host.palette.collectAsState()
    val currentLayout by host.layout.collectAsState()
    val skyIbl by host.dynamicSkyIbl.collectAsState()
    val shadowDetail by host.shadowDetail.collectAsState()
    val shadowScale by host.shadowResolutionScale.collectAsState()
    val gpuSkinning by host.gpuSkinningEnabled.collectAsState()
    val glowOn by host.glowOn.collectAsState()
    val vramBudgetMb by host.vramBudgetMb.collectAsState()
    val maxArc by host.maxAvatarComplexity.collectAsState()
    val stereoPreview by host.stereoPreviewEnabled.collectAsState()
    val xrIpdMm by host.xrIpdMm.collectAsState()
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsState()
    val xrStatus = remember(ctx) { OpenXrSessionManager(ctx).status.value }
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    var showRlvaAudit by remember { mutableStateOf(false) }
    var family by rememberSaveable { mutableStateOf(PaletteFamily.ALL) }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "settings_brand_header") {
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LinkpointLogo(Modifier.size(84.dp))
                    Text("Linkpoint", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text("Viewer: ${ViewerIdentity.IDENTITY}", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "${LayoutPacks.byKey(currentLayout).name} · ${Palettes.byKey(currentPalette).name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    UpdateSettingsRow(host)
                }
            }
            appearanceSettingsItems(
                currentLayoutKey = currentLayout,
                currentPaletteKey = currentPalette,
                selectedFamily = family,
                onSelectFamily = { family = it },
                onSelectLayout = host::setLayout,
                onSelectPalette = host::setPalette,
            )
            item(key = "divider_controls") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "header_controls") {
                Text("Controls & Input", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            item(key = "setting_open_controls") {
                OutlinedButton(
                    onClick = onOpenControls,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("settings_open_controls"),
                ) {
                    Text("Edit Keyboard (SL Defaults) & Game Controller Bindings")
                }
            }
            item(key = "divider_graphics") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "header_graphics") {
                Text("Graphics & Performance", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            item(key = "setting_sky_ibl") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(skyIbl, { on -> host.setDynamicSkyIbl(on) })
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Dynamic sky lighting")
                        Text(
                            if (skyIbl) "Sky, reflections and light follow the region's day cycle"
                            else "Off — flat sky, legacy lighting",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "setting_shadow_detail") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Shadow detail")
                    for ((v, label, note) in listOf(
                        Triple(0, "None", "No shadows"),
                        Triple(1, "Sun/Moon", "4-cascade PCF directional Sun/Moon shadow maps"),
                        Triple(2, "Sun/Moon + Projectors", "Sun/Moon CSM + contact shadows + spot projectors"),
                    )) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { host.setShadowDetail(v) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(shadowDetail == v, { host.setShadowDetail(v) })
                            Column {
                                Text(label)
                                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (shadowDetail >= 1) {
                        Spacer(Modifier.height(4.dp))
                        Text("Shadow Map Resolution Scale: %.2fx".format(shadowScale))
                        Slider(
                            value = shadowScale,
                            onValueChange = { host.setShadowResolutionScale(it) },
                            valueRange = 0.5f..1.5f,
                            modifier = Modifier.testTag("settings_shadow_scale_slider"),
                        )
                    }
                }
            }
            item(key = "setting_gpu_skinning") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(
                        checked = gpuSkinning,
                        onCheckedChange = { host.setGpuSkinningEnabled(it) },
                        modifier = Modifier.testTag("settings_gpu_skinning_toggle"),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("GPU Hardware Bone Skinning")
                        Text(
                            if (gpuSkinning) "Rigged avatars & Animesh skin on GPU via mobile-compiled prim_lit_skinned"
                            else "Off — CPU vertex skinning fallback for all rigged meshes",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "setting_glow") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Switch(glowOn, { on -> host.setGlowOn(on) })
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Glow / bloom")
                        Text(
                            if (glowOn) "Glowing faces bloom — bright faces soften into the scene"
                            else "Off — no bloom post-processing",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item(key = "setting_vram_budget") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("GPU Texture VRAM Budget: $vramBudgetMb MB")
                    Text(
                        "Caps decoded GPU texture memory with LRU eviction for smooth mobile performance",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = vramBudgetMb.toFloat(),
                        onValueChange = { host.setVramBudgetMb(it.toInt()) },
                        valueRange = 64f..1024f,
                        modifier = Modifier.testTag("settings_vram_slider"),
                    )
                }
            }
            item(key = "setting_max_arc") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Max Avatar Complexity (ARC): $maxArc")
                    Text(
                        "Residents exceeding this score render as tinted JellyDoll silhouettes to protect framerate",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Slider(
                        value = maxArc.toFloat(),
                        onValueChange = { host.setMaxAvatarComplexity(it.toInt()) },
                        valueRange = 20_000f..350_000f,
                        modifier = Modifier.testTag("settings_arc_slider"),
                    )
                }
            }
            item(key = "setting_stereo_xr") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = stereoPreview,
                            onCheckedChange = { host.setStereoPreviewEnabled(it) },
                            modifier = Modifier.testTag("settings_stereo_toggle"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("OpenXR / Stereo Dual-Eye Mode")
                            Text(
                                "Runtime: ${xrStatus.runtimeName}" +
                                    if (stereoPreview) " · Active (%.0f mm IPD)".format(xrIpdMm) else " · Off",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (stereoPreview) {
                        Text("Interpupillary Distance (IPD): %.1f mm".format(xrIpdMm), style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = xrIpdMm,
                            onValueChange = { host.setXrIpdMm(it) },
                            valueRange = 55f..74f,
                            modifier = Modifier.testTag("settings_xr_ipd_slider"),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Switch(
                                checked = xrHeadTracking,
                                onCheckedChange = { host.setXrHeadTrackingEnabled(it) },
                                enabled = xrStatus.hasRotationSensor,
                                modifier = Modifier.testTag("settings_xr_headtrack_toggle"),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text("Hardware IMU Head Tracking")
                                Text(
                                    if (xrStatus.hasRotationSensor) "Uses device rotation sensor to steer stereo view"
                                    else "No rotation-vector sensor detected on this device",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            item(key = "divider_advanced") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "header_advanced") {
                Text("Advanced & RLVa", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            item(key = "setting_rlva") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = rlvaEnabled,
                            onCheckedChange = { host.setRlvaEnabled(it) },
                            modifier = Modifier.testTag("settings_rlva_toggle"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Enable RLVa (RestrainedLove API)")
                            Text(
                                if (rlvaEnabled) "Active (${rlvaRestrictions.size} restrictions) — objects you wear can issue @commands"
                                else "Off by default — all scripted viewer restrictions are ignored",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (rlvaEnabled) {
                        OutlinedButton(
                            onClick = { showRlvaAudit = !showRlvaAudit },
                            modifier = Modifier.testTag("settings_rlva_audit_button"),
                        ) {
                            Text(if (showRlvaAudit) "Hide Active Restrictions" else "Inspect Active Restrictions (${rlvaRestrictions.size})")
                        }
                    }
                    if (showRlvaAudit) {
                        RlvaAuditSheet(host = host, onClose = { showRlvaAudit = false })
                    }
                }
            }
            storageAndCacheSettingsItems(host)
            item(key = "divider_bug_reporting") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "header_bug_reporting") {
                Text("Diagnostics & Automatic Bug Reporting", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            item(key = "setting_bug_reporting") {
                val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsState()
                val reportCount by host.bugReporter.reports.collectAsState()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Switch(
                            checked = autoCapture,
                            onCheckedChange = { host.bugReporter.setAutoCaptureEnabled(it) },
                            modifier = Modifier.testTag("settings_bug_capture_toggle"),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Automatic Crash & Error Capture")
                            Text(
                                if (autoCapture) "Active — sanitizes & records crashes, ANRs, and shader errors (${reportCount.size} stored)"
                                else "Disabled — crashes will not be automatically recorded",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenBugReports,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("settings_open_bug_reports"),
                    ) {
                        Text("Open Bug Reports & Mobile .filamat Shader Diagnostics (${reportCount.size})")
                    }
                    OutlinedButton(
                        onClick = { host.openStitchLoop(ctx) },
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("settings_open_stitch_loop"),
                    ) {
                        Text("Open Google Stitch Loop (v${BuildConfig.VERSION_NAME})")
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen(host: ViewerHost) {
    DiagnosticsAndBugReportsContent(host)
}

private enum class BlockFilter(val label: String) {
    ALL("All"),
    RESIDENTS("Residents"),
    OBJECTS("Objects"),
}

@Composable
internal fun BlockedListScreen(host: ViewerHost) {
    val entries by host.session.muteList.collectAsState()
    var filter by rememberSaveable { mutableStateOf(BlockFilter.ALL) }
    var search by rememberSaveable { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filtered = remember(entries, filter, search) {
        val q = search.trim().lowercase()
        entries.filter { e ->
            val typeOk = when (filter) {
                BlockFilter.ALL -> true
                BlockFilter.RESIDENTS -> e.type == MuteType.AGENT || e.type == MuteType.BY_NAME
                BlockFilter.OBJECTS -> e.type == MuteType.OBJECT
            }
            val queryOk = q.isEmpty() ||
                e.name.lowercase().contains(q) ||
                (e.id != MuteListCodec.NULL_UUID && e.id.toString().lowercase().contains(q))
            typeOk && queryOk
        }.sortedWith(compareBy<MuteEntry> { it.type.code }.thenBy { it.name.lowercase() })
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (f in BlockFilter.entries) {
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label) },
                        modifier = Modifier.testTag("blocked_filter_${f.name.lowercase()}"),
                    )
                }
                Spacer(Modifier.weight(1f))
                OutlinedButton(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.testTag("blocked_add_button"),
                ) { Text("Add block") }
            }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Filter blocked residents & objects") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("blocked_search_input"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (filtered.isEmpty()) {
            Empty(
                if (entries.isEmpty()) "Nobody and nothing is blocked."
                else "No blocked entries match the current filter.",
            )
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(
                    filtered,
                    key = { e -> "${e.type.code}:${e.id}:${e.name}" },
                ) { entry ->
                    val displayName = entry.name.ifBlank {
                        host.session.knownName(entry.id) ?: "—"
                    }
                    val detail = buildString {
                        append(entry.type.label)
                        if (entry.id != MuteListCodec.NULL_UUID) {
                            append(" · ")
                            append(entry.id)
                        }
                    }
                    ListItem(
                        headlineContent = { Text(displayName) },
                        supportingContent = { Text(detail, maxLines = 1) },
                        trailingContent = {
                            OutlinedButton(
                                onClick = { host.session.unmuteEntry(entry) },
                                modifier = Modifier.testTag("blocked_unblock_${entry.id}_${entry.name}"),
                            ) { Text("Unblock") }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }

    if (showAddDialog) {
        AddBlockDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { uuid, name, type ->
                when (type) {
                    MuteType.BY_NAME -> host.session.muteByName(name)
                    MuteType.OBJECT -> if (uuid != null) host.session.muteEntity(uuid, name, isObject = true)
                    else -> if (uuid != null) host.session.muteEntity(uuid, name, isObject = false)
                }
                showAddDialog = false
            },
        )
    }
}

@Composable
private fun AddBlockDialog(
    onDismiss: () -> Unit,
    onAdd: (uuid: java.util.UUID?, name: String, type: MuteType) -> Unit,
) {
    var selectedType by remember { mutableStateOf(MuteType.AGENT) }
    var name by remember { mutableStateOf("") }
    var uuidInput by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to block list") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (t in listOf(MuteType.AGENT, MuteType.OBJECT, MuteType.BY_NAME)) {
                        FilterChip(
                            selected = selectedType == t,
                            onClick = { selectedType = t; error = null },
                            label = { Text(t.label) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(if (selectedType == MuteType.BY_NAME) "Exact object/resident name" else "Display name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (selectedType != MuteType.BY_NAME) {
                    OutlinedTextField(
                        value = uuidInput,
                        onValueChange = { uuidInput = it; error = null },
                        label = { Text("UUID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (selectedType == MuteType.BY_NAME) {
                        if (name.isBlank()) {
                            error = "Enter a name to block."
                        } else {
                            onAdd(null, name.trim(), MuteType.BY_NAME)
                        }
                    } else {
                        val parsed = runCatching { java.util.UUID.fromString(uuidInput.trim()) }.getOrNull()
                        if (parsed == null || parsed == MuteListCodec.NULL_UUID) {
                            error = "Enter a valid non-null UUID."
                        } else {
                            onAdd(parsed, name.trim(), selectedType)
                        }
                    }
                },
            ) { Text("Block") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

