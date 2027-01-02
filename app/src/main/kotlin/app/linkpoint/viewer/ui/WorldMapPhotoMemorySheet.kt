package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ViewportBoundedPreviewContainer
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.scaledAvatarSize
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.world.SnapshotOutfitCreditsFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.hypot

private const val WORLD_MAP_PHOTO_MEMORY_COMPACT_HEIGHT_FRACTION: Float = 0.40f
private val WORLD_MAP_PHOTO_MEMORY_COMPACT_MIN_HEIGHT = 120.dp

/**
 * Grouped World Map photo memory pin representing one or more geo-tagged snapshots in the same
 * region cell (`gridX`, `gridY`).
 */
@Immutable
internal data class WorldMapPhotoMemoryPin(
    val gridX: Int,
    val gridY: Int,
    val regionName: String,
    val representativeX: Int,
    val representativeY: Int,
    val representativeZ: Int,
    val entries: List<SnapshotJournalEntry>,
) {
    val regionHandle: Long
        get() = ((gridX.toLong() * 256L) shl 32) or ((gridY.toLong() * 256L) and 0xFFFFFFFFL)
}

internal object WorldMapPhotoMemoryLogic {
    /**
     * Groups geo-tagged [entries] by `(gridX, gridY)` into a single badge pin per region,
     * preserving newest-first ordering inside each group.
     */
    fun groupByRegion(entries: List<SnapshotJournalEntry>): List<WorldMapPhotoMemoryPin> {
        val grouped = LinkedHashMap<Pair<Int, Int>, MutableList<SnapshotJournalEntry>>()
        for (entry in entries) {
            val gx = entry.gridX ?: continue
            val gy = entry.gridY ?: continue
            if (entry.regionName.isNullOrBlank()) continue
            val list = grouped.getOrPut(gx to gy) { ArrayList() }
            list += entry
        }
        return grouped.map { (coords, items) ->
            val sorted = items.sortedByDescending { it.capturedAtEpochMs }
            val newest = sorted.first()
            WorldMapPhotoMemoryPin(
                gridX = coords.first,
                gridY = coords.second,
                regionName = newest.regionName.orEmpty(),
                representativeX = (newest.x ?: SlurlParser.DEFAULT_X).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                representativeY = (newest.y ?: SlurlParser.DEFAULT_Y).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY),
                representativeZ = (newest.z ?: 25).coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z),
                entries = sorted,
            )
        }
    }

    /**
     * Returns the closest [WorldMapPhotoMemoryPin] within [hitRadiusPx] of `(tapX, tapY)`,
     * or `null` when no photo pin is hit.
     */
    fun hitTestPin(
        tapX: Float,
        tapY: Float,
        widthPx: Float,
        heightPx: Float,
        viewport: WorldMapViewport,
        pins: List<WorldMapPhotoMemoryPin>,
        hitRadiusPx: Float,
    ): WorldMapPhotoMemoryPin? {
        if (pins.isEmpty() || hitRadiusPx <= 0f) return null
        var bestPin: WorldMapPhotoMemoryPin? = null
        var bestDist = hitRadiusPx
        for (pin in pins) {
            val gx = pin.gridX + (pin.representativeX / 256f).coerceIn(0f, 1f)
            val gy = pin.gridY + (pin.representativeY / 256f).coerceIn(0f, 1f)
            val pt = viewport.gridToScreen(gx, gy, widthPx, heightPx)
            val dist = hypot(tapX - pt.x, tapY - pt.y)
            if (dist <= bestDist) {
                bestDist = dist
                bestPin = pin
            }
        }
        return bestPin
    }

    /**
     * Formats a compact localized capture date for a multi-photo selector chip. When multiple
     * snapshots in the same region pin share the same local calendar date, includes the short time
     * so chips remain distinguishable.
     */
    fun formatChipTimestamp(
        capturedAtEpochMs: Long,
        allCapturedAtEpochMs: List<Long>,
        locale: Locale = Locale.getDefault(),
    ): String {
        val zoneId = ZoneId.systemDefault()
        val targetDateTime = Instant.ofEpochMilli(capturedAtEpochMs).atZone(zoneId)
        val targetDate = targetDateTime.toLocalDate()
        val hasDuplicateDate = allCapturedAtEpochMs.count {
            Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() == targetDate
        } > 1
        val formatter = if (hasDuplicateDate) {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(locale)
        } else {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
                .withLocale(locale)
        }
        return formatter.format(targetDateTime)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldMapPhotoMemorySheet(
    pin: WorldMapPhotoMemoryPin,
    accountScope: String,
    journalStore: SnapshotJournalStore,
    onTeleport: (SnapshotJournalEntry) -> Unit,
    onCopySlurl: (String) -> Unit,
    onRemoveEntry: (SnapshotJournalEntry) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onCopyStyleCard: ((String) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    val density = LocalLinkpointLook.current.densityTokens
    var selectedIndex by remember(pin) { mutableIntStateOf(0) }
    var pendingRemoveEntry by remember(pin) { mutableStateOf<SnapshotJournalEntry?>(null) }
    val activeEntry = pin.entries.getOrNull(selectedIndex) ?: pin.entries.firstOrNull() ?: return

    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = activeEntry.id,
    ) {
        value = withContext(Dispatchers.IO) {
            journalStore.loadThumbnailBitmap(accountScope, activeEntry.id)
        }
    }
    DisposableEffect(thumbnailBitmap) {
        val current = thumbnailBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }
    val externalUriResolvable by produceState<Boolean?>(
        initialValue = null,
        key1 = activeEntry.contentUri,
    ) {
        value = withContext(Dispatchers.IO) {
            SnapshotJournalStore.isContentUriResolvable(context, activeEntry.contentUri)
        }
    }
    val imageBitmap = remember(thumbnailBitmap) {
        thumbnailBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val formattedDate = remember(activeEntry.capturedAtEpochMs, activeLocaleTags, activeLocale) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(activeLocale)
            .withZone(ZoneId.systemDefault())
            .format(Instant.ofEpochMilli(activeEntry.capturedAtEpochMs))
    }
    val coordLabel = remember(activeEntry, pin) {
        val cx = activeEntry.x ?: pin.representativeX
        val cy = activeEntry.y ?: pin.representativeY
        val cz = activeEntry.z ?: pin.representativeZ
        "${pin.regionName} ($cx, $cy, $cz)"
    }
    val sheetTitle = stringResource(R.string.world_map_photo_memory_title)

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = sheetTitle,
        compactHeightScrollAdaptive = true,
        modifier = modifier.testTag("world_map_photo_memory_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pin.regionName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("world_map_photo_memory_region"),
                    )
                    Text(
                        text = coordLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (pin.entries.size > 1) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.world_map_photo_memory_count,
                            pin.entries.size,
                            pin.entries.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.secondary,
                        modifier = Modifier.testTag("world_map_photo_memory_count"),
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ViewportBoundedPreviewContainer(
                aspectRatio = 16f / 9f,
                compactHeightFraction = WORLD_MAP_PHOTO_MEMORY_COMPACT_HEIGHT_FRACTION,
                minHeight = WORLD_MAP_PHOTO_MEMORY_COMPACT_MIN_HEIGHT,
                contentAlignment = Alignment.Center,
            ) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = LocalLinkpointLook.current.cardShape,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("world_map_photo_memory_preview_box"),
                ) {
                    val previewCs = MaterialTheme.colorScheme
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (imageBitmap != null) {
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = pin.regionName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("world_map_photo_memory_thumbnail"),
                            )
                        } else {
                            Icon(
                                imageVector = LinkpointIcons.Media.Camera,
                                contentDescription = null,
                                tint = previewCs.onSurfaceVariant,
                                modifier = Modifier
                                    .size(32.dp)
                                    .testTag("world_map_photo_memory_fallback_icon"),
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.world_map_photo_memory_captured_at, formattedDate),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("world_map_photo_memory_date"),
            )

            if (externalUriResolvable == false) {
                Text(
                    text = stringResource(R.string.world_map_photo_memory_file_missing),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("world_map_photo_memory_missing_notice"),
                )
            }

            if (pin.entries.size > 1) {
                val allCapturedAt = remember(pin.entries) { pin.entries.map { it.capturedAtEpochMs } }
                val memoryOptions = pin.entries.mapIndexed { idx, entry ->
                    val chipTimestamp = remember(entry.capturedAtEpochMs, allCapturedAt, activeLocaleTags, activeLocale) {
                        WorldMapPhotoMemoryLogic.formatChipTimestamp(
                            capturedAtEpochMs = entry.capturedAtEpochMs,
                            allCapturedAtEpochMs = allCapturedAt,
                            locale = activeLocale,
                        )
                    }
                    ThemedSegmentedOption(
                        value = idx,
                        label = stringResource(
                            R.string.world_map_photo_memory_item_label,
                            idx + 1,
                            chipTimestamp,
                        ),
                        testTag = "world_map_photo_memory_chip_${entry.id}",
                    )
                }
                ThemedSegmentedSelector(
                    options = memoryOptions,
                    selectedValue = selectedIndex,
                    onSelect = { selectedIndex = it },
                    scrollable = true,
                    compact = true,
                    containerTestTag = "world_map_photo_memory_selector",
                )
            }

            val styleCard = remember(activeEntry.outfitCredits) {
                SnapshotOutfitCreditsFormatter.formatStyleCard(
                    credits = activeEntry.outfitCredits,
                    onlyIncluded = false,
                )
            }
            if (styleCard != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_map_photo_memory_outfit_credits"),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_map_photo_memory_outfit_credits_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = contentCs.onSurface,
                    )
                    Text(
                        text = styleCard,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("world_map_photo_memory_style_card_text"),
                    )
                }
            }

            val slurl = activeEntry.slurl
            val photoMemoryActions = buildList {
                if (styleCard != null) {
                    add(
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.world_map_photo_memory_copy_style_card),
                            onClick = {
                                if (onCopyStyleCard != null) {
                                    onCopyStyleCard(styleCard)
                                } else {
                                    val clipLabel = context.getString(R.string.snapshot_preview_style_card_clip_label)
                                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                                    clipboard?.setPrimaryClip(ClipData.newPlainText(clipLabel, styleCard))
                                }
                            },
                            variant = ThemedButtonVariant.TONAL,
                            icon = LinkpointIcons.Action.Copy,
                            contentPadding = LocalLinkpointDensity.current.buttonContentPadding,
                            testTag = "world_map_photo_memory_copy_style_card",
                        ),
                    )
                }
                if (!slurl.isNullOrBlank()) {
                    add(
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.world_map_photo_memory_copy_slurl),
                            onClick = { onCopySlurl(slurl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            icon = LinkpointIcons.Action.Copy,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                            testTag = "world_map_photo_memory_copy_slurl",
                        ),
                    )
                }
                add(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.world_map_photo_memory_teleport),
                        onClick = { onTeleport(activeEntry) },
                        variant = ThemedButtonVariant.PRIMARY,
                        icon = LinkpointIcons.World.TeleportZap,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                        testTag = "world_map_photo_memory_teleport",
                    ),
                )
            }
            AdaptiveCardActionBar(
                actions = photoMemoryActions,
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )

            ThemedHorizontalDivider(
                style = ThemedDividerStyle.SUBTLE,
                modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
            )

            ThemedButton(
                onClick = { pendingRemoveEntry = activeEntry },
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_map_photo_memory_remove"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.world_map_photo_memory_remove))
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.listSpacing))
        }
    }

    pendingRemoveEntry?.let { entryToRemove ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_map_photo_memory_remove_confirm_title),
            message = stringResource(R.string.world_map_photo_memory_remove_confirm_body),
            confirmLabel = stringResource(R.string.world_map_photo_memory_remove),
            onConfirm = {
                pendingRemoveEntry = null
                onRemoveEntry(entryToRemove)
            },
            onDismiss = { pendingRemoveEntry = null },
            confirmTestTag = "world_map_photo_memory_remove_confirm",
            dismissTestTag = "world_map_photo_memory_remove_cancel",
        )
    }
}

@Composable
internal fun WorldMapPhotoMemoryPinTargets(
    pins: List<WorldMapPhotoMemoryPin>,
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    onSelectPin: (WorldMapPhotoMemoryPin) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
    val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
    val density = LocalDensity.current
    val hitSize = scaledAvatarSize(48.dp)
    val hitHalfPx = with(density) { (hitSize / 2f).toPx() }

    for (pin in pins) {
        val gx = pin.gridX + (pin.representativeX / 256f).coerceIn(0f, 1f)
        val gy = pin.gridY + (pin.representativeY / 256f).coerceIn(0f, 1f)
        val pt = viewport.gridToScreen(gx, gy, cw, ch)
        if (pt.x < -hitHalfPx || pt.x > cw + hitHalfPx || pt.y < -hitHalfPx || pt.y > ch + hitHalfPx) {
            continue
        }
        val pinCd = pluralStringResource(
            R.plurals.world_map_photo_memory_pin_cd,
            pin.entries.size,
            pin.regionName,
            pin.entries.size,
        )
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (pt.x - hitHalfPx).toInt(),
                        (pt.y - hitHalfPx).toInt(),
                    )
                }
                .defaultMinSize(minWidth = hitSize, minHeight = hitSize)
                .semantics {
                    contentDescription = pinCd
                }
                .themedAudioClickable(
                    shape = LocalLinkpointLook.current.badgeShape,
                    drawBorder = false,
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.world_map_photo_memory_open_action),
                ) {
                    onSelectPin(pin)
                }
                .testTag("world_map_photo_pin_${pin.gridX}_${pin.gridY}"),
            contentAlignment = Alignment.TopEnd,
        ) {
            if (pin.entries.size > 1) {
                Box(
                    modifier = Modifier
                        .padding(top = LocalLinkpointDensity.current.microSpacing, end = LocalLinkpointDensity.current.microSpacing)
                        .clip(LocalLinkpointLook.current.badgeShape)
                        .background(cs.secondaryContainer)
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp)
                        .testTag("world_map_photo_pin_badge_${pin.gridX}_${pin.gridY}"),
                ) {
                    Text(
                        text = pin.entries.size.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
