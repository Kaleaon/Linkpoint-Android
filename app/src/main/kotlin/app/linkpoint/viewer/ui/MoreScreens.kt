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
import app.linkpoint.core.tools.*
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.logo.LinkpointLogo
import java.io.File
import java.time.*
import java.time.format.DateTimeParseException

private enum class MoreScreen(val label: String) { INVENTORY("Inventory"), GROUPS("Groups"), PARCEL("Parcel"), SOUND("Sound & media"), OBJECTS("Nearby objects"), CONTACTS("Contacts"), CALENDAR("Calendar event (.ics)"), SETTINGS("Settings & appearance"), DIAGNOSTICS("Diagnostics") }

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
            MoreScreen.INVENTORY -> InventoryScreen(host)
            MoreScreen.GROUPS -> GroupsScreen(host)
            MoreScreen.PARCEL -> ParcelScreen(host)
            MoreScreen.SOUND -> SoundScreen(host)
            MoreScreen.OBJECTS -> ObjectsScreen(host)
            MoreScreen.CONTACTS -> ContactsScreen(host)
            MoreScreen.CALENDAR -> CalendarScreen()
            MoreScreen.SETTINGS -> SettingsScreen(host)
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
                share(ctx, Ics.fileName(title), ics)
            } catch (e: DateTimeParseException) { error = "Use the form 2026-11-05 19:30."
            } catch (e: IllegalArgumentException) { error = e.message }
        }) { Text("Create and share .ics") }
    }
}

private fun share(ctx: Context, name: String, ics: String) {
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, name).apply { writeText(ics) }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/calendar").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Save event").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun SettingsScreen(host: ViewerHost) {
    val currentPalette by host.palette.collectAsState()
    val currentLayout by host.layout.collectAsState()
    val skyIbl by host.dynamicSkyIbl.collectAsState()
    val shadowDetail by host.shadowDetail.collectAsState()
    val glowOn by host.glowOn.collectAsState()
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
            item(key = "divider_graphics") {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item(key = "header_graphics") {
                Text("Graphics", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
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
                        Triple(1, "Sun/Moon", "Reserved — sun shadows not built yet"),
                        Triple(2, "Sun/Moon + Projectors", "Spot lights cast shadows"),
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
        }
    }
}

@Composable
private fun DiagnosticsScreen(host: ViewerHost) {
    val s = host.session
    val state by s.state.collectAsState()
    val region by s.region.collectAsState()
    val caps by s.capabilities.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("State: $state")
        Text("Viewer: ${ViewerIdentity.IDENTITY}")
        Text("Circuit: ${s.currentCircuit?.remote ?: "—"}")
        Text("Region: ${region?.name ?: "—"} (handle ${region?.handle ?: "—"})")
        Text("Capabilities: ${if (caps.isEmpty()) "none loaded" else caps.keys.sorted().joinToString()}")
    }
}
