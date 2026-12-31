package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.LocalKeypadMode
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.rememberWindowWidthDp
import java.text.NumberFormat
import java.util.Locale

enum class BlockKeypadAxis {
    X,
    Y,
    Z,
    ;

    fun next(): BlockKeypadAxis = when (this) {
        X -> Y
        Y -> Z
        Z -> X
    }
}

sealed interface BlockKeypadHardwareKey {
    data class Digit(val value: Int) : BlockKeypadHardwareKey
    data object Backspace : BlockKeypadHardwareKey
    data object Decimal : BlockKeypadHardwareKey
    data object Confirm : BlockKeypadHardwareKey
}

fun mapBlockKeypadHardwareKey(key: Key): BlockKeypadHardwareKey? = when (key) {
    Key.Zero, Key.NumPad0 -> BlockKeypadHardwareKey.Digit(0)
    Key.One, Key.NumPad1 -> BlockKeypadHardwareKey.Digit(1)
    Key.Two, Key.NumPad2 -> BlockKeypadHardwareKey.Digit(2)
    Key.Three, Key.NumPad3 -> BlockKeypadHardwareKey.Digit(3)
    Key.Four, Key.NumPad4 -> BlockKeypadHardwareKey.Digit(4)
    Key.Five, Key.NumPad5 -> BlockKeypadHardwareKey.Digit(5)
    Key.Six, Key.NumPad6 -> BlockKeypadHardwareKey.Digit(6)
    Key.Seven, Key.NumPad7 -> BlockKeypadHardwareKey.Digit(7)
    Key.Eight, Key.NumPad8 -> BlockKeypadHardwareKey.Digit(8)
    Key.Nine, Key.NumPad9 -> BlockKeypadHardwareKey.Digit(9)
    Key.Backspace, Key.Delete -> BlockKeypadHardwareKey.Backspace
    Key.Period, Key.NumPadDot -> BlockKeypadHardwareKey.Decimal
    Key.Enter, Key.NumPadEnter -> BlockKeypadHardwareKey.Confirm
    else -> null
}

fun dispatchBlockKeypadHardwareKey(
    key: Key,
    type: KeyEventType,
    allowDecimal: Boolean,
    canConfirm: () -> Boolean,
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    onDecimal: () -> Unit,
    onConfirm: () -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): Boolean {
    if (type != KeyEventType.KeyDown) return false
    return when (val action = mapBlockKeypadHardwareKey(key)) {
        is BlockKeypadHardwareKey.Digit -> {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            onDigit(action.value)
            true
        }

        BlockKeypadHardwareKey.Backspace -> {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            onBackspace()
            true
        }

        BlockKeypadHardwareKey.Decimal -> {
            if (!allowDecimal) return false
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            onDecimal()
            true
        }

        BlockKeypadHardwareKey.Confirm -> {
            if (!canConfirm()) return false
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            onConfirm()
            true
        }

        null -> false
    }
}

private fun Modifier.blockKeypadHardwareKeys(
    allowDecimal: Boolean,
    canConfirm: () -> Boolean,
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    onDecimal: () -> Unit,
    onConfirm: () -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit = {},
): Modifier = onPreviewKeyEvent { keyEvent ->
    dispatchBlockKeypadHardwareKey(
        key = keyEvent.key,
        type = keyEvent.type,
        allowDecimal = allowDecimal,
        canConfirm = canConfirm,
        onDigit = onDigit,
        onBackspace = onBackspace,
        onDecimal = onDecimal,
        onConfirm = onConfirm,
        performUiAudio = performUiAudio,
    )
}

enum class BlockKeypadUnitPosition {
    PREFIX,
    SUFFIX,
}

/**
 * Pure numeric state, formatting, bounds validation, and SLURL coordinate helpers for
 * [BlockKeypadDialog].
 */
object BlockKeypadLogic {
    const val MIN_COORD: Int = 0
    const val MAX_COORD: Int = 512
    const val MAX_DIGITS: Int = 4
    const val DEFAULT_MAX_DIGITS: Int = 7
    private const val FALLBACK_REGION_SEGMENT: String = "Region"
    val PRESETS: List<Int> = listOf(64, 128, 192, 256)
    val DEFAULT_LINDEN_PRESETS: List<Int> = listOf(100, 250, 500, 1000)

    fun appendDigit(
        current: String,
        digit: Int,
        maxDigits: Int = MAX_DIGITS,
        maxValue: Int? = null,
        clampToMax: Boolean = false,
    ): String {
        if (digit !in 0..9) return current
        val hasDot = current.contains('.')
        val clean = if (hasDot) {
            val dotIndex = current.indexOf('.')
            val intPart = current.substring(0, dotIndex).filter { it.isDigit() }
            val fracPart = current.substring(dotIndex + 1).filter { it.isDigit() }
            "$intPart.$fracPart"
        } else {
            current.filter { it.isDigit() }
        }
        val digitCount = clean.count { it.isDigit() }
        if (digitCount >= maxDigits) return clean
        val next = if (!hasDot && clean == "0") digit.toString() else clean + digit.toString()
        if (clampToMax && maxValue != null && !hasDot) {
            val parsed = next.toLongOrNull()
            if (parsed != null && parsed > maxValue.toLong()) {
                return maxValue.coerceAtLeast(0).toString()
            }
        }
        return next
    }

    fun appendDecimal(
        current: String,
        allowDecimal: Boolean,
        maxDigits: Int = DEFAULT_MAX_DIGITS,
    ): String {
        if (!allowDecimal) return current
        if (current.contains('.')) return current
        val clean = current.filter { it.isDigit() }
        if (clean.length >= maxDigits) return clean
        return if (clean.isEmpty()) "0." else "$clean."
    }

    fun backspace(current: String): String = if (current.isEmpty()) "" else current.dropLast(1)

    fun clear(): String = ""

    fun applyPreset(
        preset: Int,
        minValue: Int = MIN_COORD,
        maxValue: Int? = MAX_COORD,
    ): String {
        val bounded = when {
            maxValue != null && maxValue < minValue -> preset.coerceAtLeast(minValue)
            maxValue != null -> preset.coerceIn(minValue, maxValue)
            else -> preset.coerceAtLeast(minValue)
        }
        return bounded.toString()
    }

    fun parseAndValidate(
        raw: String,
        minValue: Int = MIN_COORD,
        maxValue: Int? = MAX_COORD,
    ): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parsed = trimmed.toIntOrNull() ?: return null
        if (parsed < minValue) return null
        if (maxValue != null && parsed > maxValue) return null
        return parsed
    }

    fun isOutOfBounds(
        raw: String,
        minValue: Int = MIN_COORD,
        maxValue: Int? = MAX_COORD,
    ): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toIntOrNull() ?: return true
        if (parsed < minValue) return true
        if (maxValue != null && parsed > maxValue) return true
        return false
    }

    fun isBelowMin(raw: String, minValue: Int): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toIntOrNull() ?: return true
        return parsed < minValue
    }

    fun isAboveMax(raw: String, maxValue: Int?): Boolean {
        if (maxValue == null) return false
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toIntOrNull() ?: return true
        return parsed > maxValue
    }

    fun formatNumericDisplay(raw: String, locale: Locale = Locale.getDefault()): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "—"
        val parsed = trimmed.toLongOrNull() ?: return trimmed
        return NumberFormat.getIntegerInstance(locale).format(parsed)
    }

    fun formatBoundWithUnit(
        value: Int,
        unit: String,
        unitPosition: BlockKeypadUnitPosition,
        locale: Locale = Locale.getDefault(),
    ): String {
        val formattedNumber = NumberFormat.getIntegerInstance(locale).format(value)
        if (unit.isBlank()) return formattedNumber
        return when (unitPosition) {
            BlockKeypadUnitPosition.PREFIX -> "$unit $formattedNumber"
            BlockKeypadUnitPosition.SUFFIX -> "$formattedNumber $unit"
        }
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
     * Picks the default axis to focus when opening the coordinate [BlockKeypadDialog]:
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
 * General-purpose touch-friendly numeric keypad modal supporting configurable titles,
 * prefix/suffix units (such as `L$`), min/max bounds validation or clamping,
 * quick presets, and a 3x4 numeric digit matrix.
 */
@Composable
fun BlockKeypadDialog(
    title: String,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    unit: String = "L$",
    unitPosition: BlockKeypadUnitPosition = BlockKeypadUnitPosition.PREFIX,
    minValue: Int = 0,
    maxValue: Int? = null,
    presets: List<Int> = BlockKeypadLogic.DEFAULT_LINDEN_PRESETS,
    maxDigits: Int = BlockKeypadLogic.DEFAULT_MAX_DIGITS,
    initialValue: Int? = null,
    confirmLabel: String? = null,
    allowDecimal: Boolean = false,
    clampToMax: Boolean = false,
    presetPrefix: String = "",
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val performUiAudio = rememberUiAudioPerformer()

    var draft by rememberSaveable(title, initialValue) {
        mutableStateOf(initialValue?.takeIf { it >= 0 }?.toString().orEmpty())
    }
    var showOnScreenKeypad by rememberSaveable(keypadActive) {
        mutableStateOf(!keypadActive)
    }

    val outOfBounds = BlockKeypadLogic.isOutOfBounds(draft, minValue = minValue, maxValue = maxValue)
    val parsedValue = BlockKeypadLogic.parseAndValidate(draft, minValue = minValue, maxValue = maxValue)
    val canConfirm = !outOfBounds && parsedValue != null
    val resolvedConfirmLabel = confirmLabel ?: viewerStringResource("teleport_keypad_confirm", "Apply")
    val canConfirmLive: () -> Boolean = {
        !BlockKeypadLogic.isOutOfBounds(draft, minValue = minValue, maxValue = maxValue) &&
            BlockKeypadLogic.parseAndValidate(draft, minValue = minValue, maxValue = maxValue) != null
    }
    val confirmDraft: () -> Unit = {
        val liveValue = BlockKeypadLogic.parseAndValidate(draft, minValue = minValue, maxValue = maxValue)
        if (liveValue != null && !BlockKeypadLogic.isOutOfBounds(draft, minValue = minValue, maxValue = maxValue)) {
            onConfirm(liveValue)
        }
    }

    val boundsErrorText = if (outOfBounds) {
        val minText = BlockKeypadLogic.formatBoundWithUnit(minValue, unit, unitPosition, locale)
        val maxText = maxValue?.let { BlockKeypadLogic.formatBoundWithUnit(it, unit, unitPosition, locale) }
        when {
            maxText != null && BlockKeypadLogic.isAboveMax(draft, maxValue) -> {
                viewerStringResource("block_keypad_bounds_max_error", "Value cannot exceed %1\$s", maxText)
            }

            maxText != null -> {
                viewerStringResource("block_keypad_bounds_range_error", "Enter a value between %1\$s and %2\$s", minText, maxText)
            }

            else -> {
                viewerStringResource("block_keypad_bounds_min_error", "Value must be at least %1\$s", minText)
            }
        }
    } else {
        null
    }

    val hostDensity = LocalDensity.current
    val bodySpacing = if (keypadActive) density.listSpacing.coerceAtMost(4.dp) else density.listSpacing
    val actionButtonPadding = if (keypadActive) {
        PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    } else {
        ButtonDefaults.ContentPadding
    }

    ThemedDialog(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        widthFraction = if (keypadActive) 0.96f else 0.92f,
        maxHeight = if (keypadActive) 533.dp else 680.dp,
        bodyHorizontalPadding = if (keypadActive) 10.dp else Dp.Unspecified,
        modifier = modifier
            .testTag("block_keypad_dialog")
            .blockKeypadHardwareKeys(
                allowDecimal = allowDecimal,
                canConfirm = canConfirmLive,
                onDigit = { digit ->
                    draft = BlockKeypadLogic.appendDigit(
                        current = draft,
                        digit = digit,
                        maxDigits = maxDigits,
                        maxValue = maxValue,
                        clampToMax = clampToMax,
                    )
                },
                onBackspace = { draft = BlockKeypadLogic.backspace(draft) },
                onDecimal = {
                    draft = BlockKeypadLogic.appendDecimal(
                        current = draft,
                        allowDecimal = allowDecimal,
                        maxDigits = maxDigits,
                    )
                },
                onConfirm = confirmDraft,
                performUiAudio = performUiAudio,
            ),
        softKeyLeft = SoftKeyAction(
            label = viewerStringResource("teleport_keypad_clear", "CLR"),
            enabled = draft.isNotEmpty(),
            onInvoke = { draft = BlockKeypadLogic.clear() },
        ),
        softKeyCenter = SoftKeyAction(
            label = resolvedConfirmLabel,
            enabled = canConfirm,
            onInvoke = confirmDraft,
        ),
        softKeyRight = SoftKeyAction(
            label = viewerStringResource("action_cancel", "Cancel"),
            sound = null,
            allowDuringTextInput = true,
            onInvoke = onDismiss,
        ),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = actionButtonPadding,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_cancel"),
            ) {
                Text(viewerStringResource("action_cancel", "Cancel"), fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                enabled = canConfirm,
                onClick = confirmDraft,
                contentPadding = actionButtonPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.primary,
                    contentColor = contentCs.onPrimary,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_confirm"),
            ) {
                Text(
                    text = resolvedConfirmLabel,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalDensity provides hostDensity) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(bodySpacing),
            ) {
                BlockKeypadReadoutWell(
                    displayValue = BlockKeypadLogic.formatNumericDisplay(draft, locale),
                    unit = unit,
                    unitPosition = unitPosition,
                    outOfBounds = outOfBounds,
                    boundsErrorText = boundsErrorText,
                    compact = keypadActive,
                )

                if (presets.isNotEmpty() && !(keypadActive && showOnScreenKeypad)) {
                    BlockKeypadPresetRow(
                        presets = presets,
                        activeDraft = draft,
                        presetPrefix = presetPrefix,
                        onPresetClick = { preset ->
                            draft = BlockKeypadLogic.applyPreset(
                                preset = preset,
                                minValue = minValue,
                                maxValue = maxValue,
                            )
                        },
                    )
                }

                if (keypadActive) {
                    BlockKeypadHardwareInputToggle(
                        expanded = showOnScreenKeypad,
                        onToggle = { showOnScreenKeypad = !showOnScreenKeypad },
                    )
                }

                if (showOnScreenKeypad) {
                    BlockKeypadDigitMatrix(
                        clearContentDescription = viewerStringResource("block_keypad_clear_value_cd", "Clear value"),
                        onDigit = { digit ->
                            draft = BlockKeypadLogic.appendDigit(
                                current = draft,
                                digit = digit,
                                maxDigits = maxDigits,
                                maxValue = maxValue,
                                clampToMax = clampToMax,
                            )
                        },
                        onClear = { draft = BlockKeypadLogic.clear() },
                        onBackspace = { draft = BlockKeypadLogic.backspace(draft) },
                        allowDecimal = allowDecimal,
                        onDecimal = {
                            draft = BlockKeypadLogic.appendDecimal(
                                current = draft,
                                allowDecimal = allowDecimal,
                                maxDigits = maxDigits,
                            )
                        },
                    )
                }
            }
        }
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
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val initialCoords = remember(currentSlurl) { BlockKeypadLogic.extractCoordinatesFromSlurl(currentSlurl) }
    var activeAxis by rememberSaveable { mutableStateOf(BlockKeypadLogic.defaultAxisForSlurl(currentSlurl)) }
    var xDraft by rememberSaveable { mutableStateOf(initialCoords.first?.toString().orEmpty()) }
    var yDraft by rememberSaveable { mutableStateOf(initialCoords.second?.toString().orEmpty()) }
    var zDraft by rememberSaveable { mutableStateOf(initialCoords.third?.toString().orEmpty()) }
    var showOnScreenKeypad by rememberSaveable(keypadActive) {
        mutableStateOf(!keypadActive)
    }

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
    val canConfirmCoordinatesLive: () -> Boolean = {
        val liveCurrent = activeDraft()
        val liveOutOfBounds = BlockKeypadLogic.isOutOfBounds(liveCurrent) ||
            BlockKeypadLogic.isOutOfBounds(xDraft) ||
            BlockKeypadLogic.isOutOfBounds(yDraft) ||
            BlockKeypadLogic.isOutOfBounds(zDraft)
        !liveOutOfBounds && (
            BlockKeypadLogic.parseAndValidate(xDraft) != null ||
                BlockKeypadLogic.parseAndValidate(yDraft) != null ||
                BlockKeypadLogic.parseAndValidate(zDraft) != null
            )
    }
    val confirmCoordinates: () -> Unit = {
        val liveCurrent = activeDraft()
        val liveOutOfBounds = BlockKeypadLogic.isOutOfBounds(liveCurrent) ||
            BlockKeypadLogic.isOutOfBounds(xDraft) ||
            BlockKeypadLogic.isOutOfBounds(yDraft) ||
            BlockKeypadLogic.isOutOfBounds(zDraft)
        val liveActive = BlockKeypadLogic.parseAndValidate(liveCurrent)
        val liveX = BlockKeypadLogic.parseAndValidate(xDraft)
        val liveY = BlockKeypadLogic.parseAndValidate(yDraft)
        val liveZ = BlockKeypadLogic.parseAndValidate(zDraft)
        if (!liveOutOfBounds && (liveX != null || liveY != null || liveZ != null)) {
            val updated = if (liveActive != null && xDraft.isEmpty() && yDraft.isEmpty() && zDraft.isEmpty()) {
                BlockKeypadLogic.applyCoordinateToSlurl(
                    currentSlurl = currentSlurl,
                    coordValue = liveActive,
                    axis = activeAxis,
                    defaultRegion = defaultRegion,
                )
            } else {
                BlockKeypadLogic.applyCoordinatesToSlurl(
                    currentSlurl = currentSlurl,
                    x = liveX,
                    y = liveY,
                    z = liveZ,
                    defaultRegion = defaultRegion,
                )
            }
            onConfirmSlurl(updated)
        }
    }

    val boundsErrorText = if (outOfBounds) {
        viewerStringResource(
            "teleport_keypad_bounds_error",
            "Coordinate must be %1\$d–%2\$d",
            BlockKeypadLogic.MIN_COORD,
            BlockKeypadLogic.MAX_COORD,
        )
    } else {
        null
    }

    val performUiAudio = rememberUiAudioPerformer()
    val hostDensity = LocalDensity.current
    val bodySpacing = if (keypadActive) density.listSpacing.coerceAtMost(4.dp) else density.listSpacing
    val actionButtonPadding = if (keypadActive) {
        PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    } else {
        ButtonDefaults.ContentPadding
    }

    ThemedDialog(
        title = viewerStringResource("teleport_keypad_title", "Coordinate Keypad"),
        onDismissRequest = onDismiss,
        widthFraction = if (keypadActive) 0.96f else 0.92f,
        maxHeight = if (keypadActive) 533.dp else 680.dp,
        bodyHorizontalPadding = if (keypadActive) 10.dp else Dp.Unspecified,
        modifier = modifier
            .testTag("block_keypad_dialog")
            .blockKeypadHardwareKeys(
                allowDecimal = false,
                canConfirm = canConfirmCoordinatesLive,
                onDigit = { digit -> updateActiveDraft(BlockKeypadLogic.appendDigit(activeDraft(), digit)) },
                onBackspace = { updateActiveDraft(BlockKeypadLogic.backspace(activeDraft())) },
                onDecimal = {},
                onConfirm = confirmCoordinates,
                performUiAudio = performUiAudio,
            ),
        softKeyLeft = SoftKeyAction(
            label = viewerStringResource("block_keypad_next_axis", "Next axis"),
            onInvoke = { activeAxis = activeAxis.next() },
        ),
        softKeyCenter = SoftKeyAction(
            label = viewerStringResource("teleport_keypad_confirm", "Apply"),
            enabled = canConfirm,
            onInvoke = confirmCoordinates,
        ),
        softKeyRight = SoftKeyAction(
            label = viewerStringResource("action_cancel", "Cancel"),
            sound = null,
            allowDuringTextInput = true,
            onInvoke = onDismiss,
        ),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = actionButtonPadding,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_cancel"),
            ) {
                Text(viewerStringResource("action_cancel", "Cancel"), fontWeight = FontWeight.SemiBold)
            }
        },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                enabled = canConfirm,
                onClick = confirmCoordinates,
                contentPadding = actionButtonPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.primary,
                    contentColor = contentCs.onPrimary,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("block_keypad_confirm"),
            ) {
                Text(viewerStringResource("teleport_keypad_confirm", "Apply"), fontWeight = FontWeight.Bold)
            }
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalDensity provides hostDensity) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(bodySpacing),
            ) {
                // Axis selector (X / Y / Z)
                val axes = listOf(
                    Triple(BlockKeypadAxis.X, viewerStringResource("teleport_keypad_axis_x", "X"), xDraft),
                    Triple(BlockKeypadAxis.Y, viewerStringResource("teleport_keypad_axis_y", "Y"), yDraft),
                    Triple(BlockKeypadAxis.Z, viewerStringResource("teleport_keypad_axis_z", "Z"), zDraft),
                )
                if (shouldStackAxisButtons(currentEffectiveFontScale())) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(bodySpacing),
                    ) {
                        axes.forEach { (axis, label, draft) ->
                            BlockKeypadAxisButton(
                                axis = axis,
                                label = label,
                                draft = draft,
                                selected = activeAxis == axis,
                                onClick = { activeAxis = axis },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(bodySpacing),
                    ) {
                        axes.forEach { (axis, label, draft) ->
                            BlockKeypadAxisButton(
                                axis = axis,
                                label = label,
                                draft = draft,
                                selected = activeAxis == axis,
                                onClick = { activeAxis = axis },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                BlockKeypadReadoutWell(
                    displayValue = currentDraft.ifBlank { "—" },
                    unit = "",
                    unitPosition = BlockKeypadUnitPosition.SUFFIX,
                    outOfBounds = outOfBounds,
                    boundsErrorText = boundsErrorText,
                    compact = keypadActive,
                )

                if (!keypadActive) {
                    Text(
                        text = viewerStringResource("teleport_keypad_presets_label", "Quick presets"),
                        style = MaterialTheme.typography.labelSmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                }
                BlockKeypadPresetRow(
                    presets = BlockKeypadLogic.PRESETS,
                    activeDraft = currentDraft,
                    presetPrefix = "",
                    onPresetClick = { preset -> updateActiveDraft(BlockKeypadLogic.applyPreset(preset)) },
                )

                if (keypadActive) {
                    BlockKeypadHardwareInputToggle(
                        expanded = showOnScreenKeypad,
                        onToggle = { showOnScreenKeypad = !showOnScreenKeypad },
                    )
                }

                if (showOnScreenKeypad) {
                    BlockKeypadDigitMatrix(
                        clearContentDescription = viewerStringResource("teleport_keypad_clear_cd", "Clear coordinate"),
                        onDigit = { digit -> updateActiveDraft(BlockKeypadLogic.appendDigit(currentDraft, digit)) },
                        onClear = { updateActiveDraft(BlockKeypadLogic.clear()) },
                        onBackspace = { updateActiveDraft(BlockKeypadLogic.backspace(currentDraft)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockKeypadAxisButton(
    axis: BlockKeypadAxis,
    label: String,
    draft: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val monoFont = LocalLinkpointLook.current.monoFontFamily
    val axisValueLabel = draft.ifBlank { "—" }
    ThemedButton(
        onClick = onClick,
        variant = if (selected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        selected = selected,
        semanticsRole = Role.Tab,
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
        ),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("block_keypad_axis_${axis.name.lowercase()}"),
    ) {
        Text(
            text = "$label: $axisValueLabel",
            fontFamily = monoFont,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

fun formatBlockKeypadReadoutAnnouncement(
    displayValue: String,
    unit: String,
    unitPosition: BlockKeypadUnitPosition,
): String {
    val cleanValue = displayValue.trim()
    val cleanUnit = unit.trim()
    if (cleanUnit.isEmpty()) return cleanValue
    if (cleanValue.isEmpty()) return cleanUnit
    return when (unitPosition) {
        BlockKeypadUnitPosition.PREFIX -> "$cleanUnit $cleanValue"
        BlockKeypadUnitPosition.SUFFIX -> "$cleanValue $cleanUnit"
    }
}

@Composable
private fun BlockKeypadReadoutWell(
    displayValue: String,
    unit: String,
    unitPosition: BlockKeypadUnitPosition,
    outOfBounds: Boolean,
    boundsErrorText: String?,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val monoFont = look.monoFontFamily
    val accentColor = if (outOfBounds) cs.error else cs.primary
    val readoutStyle = if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium
    val readoutAnnouncement = formatBlockKeypadReadoutAnnouncement(
        displayValue = displayValue,
        unit = unit,
        unitPosition = unitPosition,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLowest,
        borderColor = if (outOfBounds) cs.error else null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = if (compact) LocalLinkpointDensity.current.compactSpacing else LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                horizontalAlignment = Alignment.End,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(announcement = readoutAnnouncement),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (unit.isNotBlank() && unitPosition == BlockKeypadUnitPosition.PREFIX) {
                        Text(
                            text = unit,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = monoFont,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .semantics { hideFromAccessibility() }
                                .testTag("block_keypad_unit"),
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = displayValue,
                            style = readoutStyle.copy(
                                fontFamily = monoFont,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = accentColor,
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .semantics { hideFromAccessibility() }
                                .testTag("block_keypad_display"),
                        )
                        if (unit.isNotBlank() && unitPosition == BlockKeypadUnitPosition.SUFFIX) {
                            Text(
                                text = unit,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = monoFont,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier
                                    .semantics { hideFromAccessibility() }
                                    .testTag("block_keypad_unit"),
                            )
                        }
                    }
                }
                if (outOfBounds && !boundsErrorText.isNullOrBlank()) {
                    Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        text = boundsErrorText,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointAssertiveAlert()
                            .testTag("block_keypad_bounds_error"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockKeypadHardwareInputToggle(
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing.coerceAtMost(4.dp)),
    ) {
        Text(
            text = viewerStringResource("block_keypad_hardware_hint", "Type digits on keypad • Enter to confirm"),
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("block_keypad_hardware_hint"),
        )
        ThemedButton(
            onClick = onToggle,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .linkpointExpandableSemantics(expanded = expanded)
                .testTag("block_keypad_toggle_matrix"),
        ) {
            Text(
                text = stringResource(
                    if (expanded) {
                        ViewerResourceBridge.stringResByName("block_keypad_hide_onscreen_pad", "Hide on-screen keypad")
                    } else {
                        ViewerResourceBridge.stringResByName("block_keypad_show_onscreen_pad", "Show on-screen keypad")
                    },
                ),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private val BLOCK_KEYPAD_NARROW_SCREEN_BREAKPOINT = 360.dp
private val BLOCK_KEYPAD_NARROW_CONTAINER_BREAKPOINT = 320.dp
private const val BLOCK_KEYPAD_PRESET_GRID_FONT_SCALE = 1.3f
private const val BLOCK_KEYPAD_AXIS_STACK_FONT_SCALE = 1.5f

fun shouldUseTwoByTwoPresetGrid(
    screenWidth: Dp,
    containerWidth: Dp,
    fontScale: Float,
    presetCount: Int,
): Boolean {
    if (presetCount <= 3) return false
    val isNarrow = screenWidth < BLOCK_KEYPAD_NARROW_SCREEN_BREAKPOINT ||
        containerWidth < BLOCK_KEYPAD_NARROW_CONTAINER_BREAKPOINT
    return isNarrow || fontScale >= BLOCK_KEYPAD_PRESET_GRID_FONT_SCALE
}

fun shouldStackAxisButtons(fontScale: Float): Boolean = fontScale >= BLOCK_KEYPAD_AXIS_STACK_FONT_SCALE

@Composable
private fun BlockKeypadPresetRow(
    presets: List<Int>,
    activeDraft: String,
    presetPrefix: String,
    onPresetClick: (Int) -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val screenWidth = rememberWindowWidthDp()
    val effectiveFontScale = currentEffectiveFontScale()
    val gridSpacing = if (screenWidth < BLOCK_KEYPAD_NARROW_SCREEN_BREAKPOINT) {
        density.listSpacing.coerceAtMost(4.dp)
    } else {
        density.listSpacing
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val useTwoByTwoGrid = shouldUseTwoByTwoPresetGrid(
            screenWidth = screenWidth,
            containerWidth = maxWidth,
            fontScale = effectiveFontScale,
            presetCount = presets.size,
        )
        if (useTwoByTwoGrid) {
            AdaptiveTwoColumnGrid(
                items = presets,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = gridSpacing,
                verticalSpacing = gridSpacing,
                minTwoColumnWidth = 200.dp,
                collapseFontScale = Float.POSITIVE_INFINITY,
            ) { preset, itemModifier ->
                BlockKeypadPresetButton(
                    preset = preset,
                    selected = activeDraft == preset.toString(),
                    presetPrefix = presetPrefix,
                    onClick = { onPresetClick(preset) },
                    modifier = itemModifier,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                presets.forEach { preset ->
                    BlockKeypadPresetButton(
                        preset = preset,
                        selected = activeDraft == preset.toString(),
                        presetPrefix = presetPrefix,
                        onClick = { onPresetClick(preset) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BlockKeypadPresetButton(
    preset: Int,
    selected: Boolean,
    presetPrefix: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val monoFont = LocalLinkpointLook.current.monoFontFamily
    ThemedButton(
        onClick = onClick,
        variant = if (selected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        selected = selected,
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.compactSpacing,
            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
        ),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("block_keypad_preset_$preset"),
    ) {
        Text(
            text = "$presetPrefix$preset",
            fontFamily = monoFont,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun BlockKeypadDigitMatrix(
    clearContentDescription: String,
    onDigit: (Int) -> Unit,
    onClear: () -> Unit,
    onBackspace: () -> Unit,
    allowDecimal: Boolean = false,
    onDecimal: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val rows = listOf(
        listOf(7, 8, 9),
        listOf(4, 5, 6),
        listOf(1, 2, 3),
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
                        onClick = { onDigit(digit) },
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
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = density.listSpacing,
        ) { itemModifier ->
            val decimalCd = viewerStringResource("block_keypad_decimal_cd", "Decimal point")
            ThemedButton(
                onClick = if (allowDecimal) onDecimal else onClear,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = itemModifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = if (allowDecimal) decimalCd else clearContentDescription
                    }
                    .testTag(if (allowDecimal) "block_keypad_decimal" else "block_keypad_clear"),
            ) {
                Text(
                    text = if (allowDecimal) "." else viewerStringResource("teleport_keypad_clear", "CLR"),
                    color = if (allowDecimal) cs.onSurface else cs.error,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            ThemedButton(
                onClick = { onDigit(0) },
                variant = ThemedButtonVariant.TONAL,
                modifier = itemModifier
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
            val backspaceCd = viewerStringResource("teleport_keypad_backspace_cd", "Backspace")
            ThemedButton(
                onClick = onBackspace,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = itemModifier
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
