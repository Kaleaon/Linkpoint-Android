package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook

enum class BlockKeypadAxis {
    X,
    Y,
    Z,
}

/**
 * Pure state and SLURL coordinate helpers for [BlockKeypadDialog].
 */
object BlockKeypadLogic {
    const val MIN_COORD: Int = 0
    const val MAX_COORD: Int = 512
    const val MAX_DIGITS: Int = 4
    private const val FALLBACK_REGION_SEGMENT: String = "Region"
    val PRESETS: List<Int> = listOf(64, 128, 192, 256)

    fun appendDigit(current: String, digit: Int): String {
        if (digit !in 0..9) return current
        val clean = current.filter { it.isDigit() }
        if (clean.length >= MAX_DIGITS) return clean
        if (clean == "0") return digit.toString()
        return clean + digit.toString()
    }

    fun backspace(current: String): String = if (current.isEmpty()) "" else current.dropLast(1)

    fun clear(): String = ""

    fun applyPreset(preset: Int): String = preset.coerceIn(MIN_COORD, MAX_COORD).toString()

    fun parseAndValidate(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toIntOrNull() ?: return null
        return parsed.takeIf { it in MIN_COORD..MAX_COORD }
    }

    fun isOutOfBounds(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toIntOrNull() ?: return true
        return parsed !in MIN_COORD..MAX_COORD
    }

    /**
     * Extracts existing `(x, y, z)` integer coordinate segments from a SLURL or `Region/x/y/z` string.
     */
    fun extractCoordinatesFromSlurl(slurl: String): Triple<Int?, Int?, Int?> {
        val parts = splitSlurlPrefixAndSegments(slurl).second
        val x = parts.getOrNull(1)?.toIntOrNull()
        val y = parts.getOrNull(2)?.toIntOrNull()
        val z = parts.getOrNull(3)?.toIntOrNull()
        return Triple(x, y, z)
    }

    /**
     * Picks the default axis to focus when opening [BlockKeypadDialog]:
     * the first missing coordinate segment (`X`, then `Y`, then `Z`), or `X` when all three exist.
     */
    fun defaultAxisForSlurl(slurl: String): BlockKeypadAxis {
        val (x, y, z) = extractCoordinatesFromSlurl(slurl)
        return when {
            x == null -> BlockKeypadAxis.X
            y == null -> BlockKeypadAxis.Y
            z == null -> BlockKeypadAxis.Z
            else -> BlockKeypadAxis.X
        }
    }

    /**
     * Appends or updates a single coordinate segment in [currentSlurl].
     * When [axis] is `null`, appends to the next missing coordinate slot (or replaces Z when full).
     */
    fun applyCoordinateToSlurl(
        currentSlurl: String,
        coordValue: Int,
        axis: BlockKeypadAxis? = null,
        defaultRegion: String = "",
    ): String {
        val clamped = coordValue.coerceIn(MIN_COORD, MAX_COORD)
        val (prefix, segments) = splitSlurlPrefixAndSegments(currentSlurl)
        val region = resolveRegionSegment(segments, defaultRegion)
        val existingX = segments.getOrNull(1)?.toIntOrNull()
        val existingY = segments.getOrNull(2)?.toIntOrNull()
        val existingZ = segments.getOrNull(3)?.toIntOrNull()
        val targetAxis = axis ?: when {
            existingX == null -> BlockKeypadAxis.X
            existingY == null -> BlockKeypadAxis.Y
            else -> BlockKeypadAxis.Z
        }
        return when (targetAxis) {
            BlockKeypadAxis.X -> {
                val tail = buildList {
                    add(clamped.toString())
                    if (existingY != null) add(existingY.toString())
                    if (existingY != null && existingZ != null) add(existingZ.toString())
                }
                "$prefix$region/${tail.joinToString("/")}"
            }

            BlockKeypadAxis.Y -> {
                val xVal = existingX ?: 128
                val tail = buildList {
                    add(xVal.toString())
                    add(clamped.toString())
                    if (existingZ != null) add(existingZ.toString())
                }
                "$prefix$region/${tail.joinToString("/")}"
            }

            BlockKeypadAxis.Z -> {
                val xVal = existingX ?: 128
                val yVal = existingY ?: 128
                "$prefix$region/$xVal/$yVal/$clamped"
            }
        }
    }

    /**
     * Updates [currentSlurl] with any non-null `(x, y, z)` coordinates while preserving its scheme
     * prefix and region name.
     */
    fun applyCoordinatesToSlurl(
        currentSlurl: String,
        x: Int?,
        y: Int?,
        z: Int?,
        defaultRegion: String = "",
    ): String {
        val (prefix, segments) = splitSlurlPrefixAndSegments(currentSlurl)
        val region = resolveRegionSegment(segments, defaultRegion)
        val coordParts = buildList {
            if (x != null || y != null || z != null) {
                add((x ?: 128).coerceIn(MIN_COORD, MAX_COORD).toString())
            }
            if (y != null || z != null) {
                add((y ?: 128).coerceIn(MIN_COORD, MAX_COORD).toString())
            }
            if (z != null) {
                add(z.coerceIn(MIN_COORD, MAX_COORD).toString())
            }
        }
        return if (coordParts.isEmpty()) {
            "$prefix$region"
        } else {
            "$prefix$region/${coordParts.joinToString("/")}"
        }
    }

    private fun resolveRegionSegment(segments: List<String>, defaultRegion: String): String {
        val fromSlurl = segments.firstOrNull()?.trim().orEmpty()
        if (fromSlurl.isNotEmpty()) return fromSlurl
        val fromDefault = defaultRegion.trim()
        if (fromDefault.isNotEmpty()) return fromDefault
        return FALLBACK_REGION_SEGMENT
    }

    private fun splitSlurlPrefixAndSegments(raw: String): Pair<String, List<String>> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "secondlife://" to emptyList()
        val prefixes = listOf(
            "secondlife://",
            "hop://",
            "https://maps.secondlife.com/secondlife/",
            "http://maps.secondlife.com/secondlife/",
        )
        val matchedPrefix = prefixes.firstOrNull { trimmed.startsWith(it, ignoreCase = true) }
        val prefix = if (matchedPrefix != null) trimmed.substring(0, matchedPrefix.length) else ""
        val remainder = trimmed.substring(prefix.length).trim('/')
        if (remainder.isEmpty()) return prefix to emptyList()
        return prefix to remainder.split('/').filter { it.isNotEmpty() }
    }
}

/**
 * Touch-friendly numeric coordinate keypad modal (`0–512`) with quick presets (`64`, `128`, `192`, `256`),
 * X/Y/Z axis tabs, backspace, clear, and inline bounds validation.
 */
@Composable
fun BlockKeypadDialog(
    currentSlurl: String,
    defaultRegion: String,
    onConfirmSlurl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val initialCoords = remember(currentSlurl) { BlockKeypadLogic.extractCoordinatesFromSlurl(currentSlurl) }
    var activeAxis by rememberSaveable { mutableStateOf(BlockKeypadLogic.defaultAxisForSlurl(currentSlurl)) }
    var xDraft by rememberSaveable { mutableStateOf(initialCoords.first?.toString().orEmpty()) }
    var yDraft by rememberSaveable { mutableStateOf(initialCoords.second?.toString().orEmpty()) }
    var zDraft by rememberSaveable { mutableStateOf(initialCoords.third?.toString().orEmpty()) }

    fun activeDraft(): String = when (activeAxis) {
        BlockKeypadAxis.X -> xDraft
        BlockKeypadAxis.Y -> yDraft
        BlockKeypadAxis.Z -> zDraft
    }

    fun updateActiveDraft(next: String) {
        when (activeAxis) {
            BlockKeypadAxis.X -> xDraft = next
            BlockKeypadAxis.Y -> yDraft = next
            BlockKeypadAxis.Z -> zDraft = next
        }
    }

    val currentDraft = activeDraft()
    val outOfBounds = BlockKeypadLogic.isOutOfBounds(currentDraft) ||
        BlockKeypadLogic.isOutOfBounds(xDraft) ||
        BlockKeypadLogic.isOutOfBounds(yDraft) ||
        BlockKeypadLogic.isOutOfBounds(zDraft)
    val parsedActive = BlockKeypadLogic.parseAndValidate(currentDraft)
    val parsedX = BlockKeypadLogic.parseAndValidate(xDraft)
    val parsedY = BlockKeypadLogic.parseAndValidate(yDraft)
    val parsedZ = BlockKeypadLogic.parseAndValidate(zDraft)
    val canConfirm = !outOfBounds && (parsedX != null || parsedY != null || parsedZ != null)

    ThemedDialog(
        title = stringResource(R.string.teleport_keypad_title),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("block_keypad_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel), fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = canConfirm,
                onClick = {
                    val updated = if (parsedActive != null && xDraft.isEmpty() && yDraft.isEmpty() && zDraft.isEmpty()) {
                        BlockKeypadLogic.applyCoordinateToSlurl(
                            currentSlurl = currentSlurl,
                            coordValue = parsedActive,
                            axis = activeAxis,
                            defaultRegion = defaultRegion,
                        )
                    } else {
                        BlockKeypadLogic.applyCoordinatesToSlurl(
                            currentSlurl = currentSlurl,
                            x = parsedX,
                            y = parsedY,
                            z = parsedZ,
                            defaultRegion = defaultRegion,
                        )
                    }
                    onConfirmSlurl(updated)
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_confirm"),
            ) {
                Text(stringResource(R.string.teleport_keypad_confirm), fontWeight = FontWeight.Bold)
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Axis selector row (X / Y / Z)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val axes = listOf(
                    Triple(BlockKeypadAxis.X, stringResource(R.string.teleport_keypad_axis_x), xDraft),
                    Triple(BlockKeypadAxis.Y, stringResource(R.string.teleport_keypad_axis_y), yDraft),
                    Triple(BlockKeypadAxis.Z, stringResource(R.string.teleport_keypad_axis_z), zDraft),
                )
                axes.forEach { (axis, label, draft) ->
                    val selected = activeAxis == axis
                    val axisValueLabel = draft.ifBlank { "—" }
                    ThemedButton(
                        onClick = { activeAxis = axis },
                        variant = if (selected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("block_keypad_axis_${axis.name.lowercase()}"),
                    ) {
                        Text(
                            text = "$label: $axisValueLabel",
                            fontFamily = monoFont,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Live numeric readout
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.tileShape,
                containerColor = cs.surfaceContainerLowest,
                border = look.borderStroke(if (outOfBounds) cs.error else cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                    horizontalAlignment = Alignment.End,
                ) {
                    Text(
                        text = currentDraft.ifBlank { "—" },
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = monoFont,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (outOfBounds) cs.error else cs.primary,
                        textAlign = TextAlign.End,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("block_keypad_display"),
                    )
                    if (outOfBounds) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                R.string.teleport_keypad_bounds_error,
                                BlockKeypadLogic.MIN_COORD,
                                BlockKeypadLogic.MAX_COORD,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointAssertiveAlert()
                                .testTag("block_keypad_bounds_error"),
                        )
                    }
                }
            }

            // Quick presets row (64, 128, 192, 256)
            Text(
                text = stringResource(R.string.teleport_keypad_presets_label),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                BlockKeypadLogic.PRESETS.forEach { preset ->
                    ThemedButton(
                        onClick = { updateActiveDraft(BlockKeypadLogic.applyPreset(preset)) },
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("block_keypad_preset_$preset"),
                    ) {
                        Text(
                            text = preset.toString(),
                            fontFamily = monoFont,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // 3x4 numeric digit matrix
            val rows = listOf(
                listOf(1, 2, 3),
                listOf(4, 5, 6),
                listOf(7, 8, 9),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                rows.forEach { rowDigits ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        rowDigits.forEach { digit ->
                            ThemedButton(
                                onClick = { updateActiveDraft(BlockKeypadLogic.appendDigit(currentDraft, digit)) },
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("block_keypad_digit_$digit"),
                            ) {
                                Text(
                                    text = digit.toString(),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = monoFont,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    val clearCd = stringResource(R.string.teleport_keypad_clear_cd)
                    ThemedButton(
                        onClick = { updateActiveDraft(BlockKeypadLogic.clear()) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = clearCd }
                            .testTag("block_keypad_clear"),
                    ) {
                        Text(
                            text = stringResource(R.string.teleport_keypad_clear),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    ThemedButton(
                        onClick = { updateActiveDraft(BlockKeypadLogic.appendDigit(currentDraft, 0)) },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("block_keypad_digit_0"),
                    ) {
                        Text(
                            text = "0",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = monoFont,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                    val backspaceCd = stringResource(R.string.teleport_keypad_backspace_cd)
                    ThemedButton(
                        onClick = { updateActiveDraft(BlockKeypadLogic.backspace(currentDraft)) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("block_keypad_backspace"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Backspace,
                            contentDescription = backspaceCd,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
