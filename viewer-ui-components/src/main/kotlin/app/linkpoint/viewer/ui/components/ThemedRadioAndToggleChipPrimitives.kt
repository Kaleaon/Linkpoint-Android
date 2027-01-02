package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.LayoutScopeMarker
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook

/**
 * Shared radio-chip DSL exposing both composable-label and string-label [RadioChip] overloads
 * wired to `Role.RadioButton` and [AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT].
 */
@LayoutScopeMarker
@Immutable
interface ThemedRadioChipScope {
    @Composable
    fun RadioChip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier = Modifier,
        enabled: Boolean = true,
        leadingIcon: (@Composable () -> Unit)? = null,
        shape: Shape? = null,
        playInteractionSound: Boolean = true,
        respectLookChips: Boolean = false,
        compactHairline: Boolean = false,
        interactionSource: MutableInteractionSource? = null,
        accent: Color? = null,
        contentDescription: String? = null,
        stateDescription: String? = null,
        accessibilityLabel: String? = null,
        trailingContent: (@Composable RowScope.() -> Unit)? = null,
        onClickLabel: String? = null,
    )

    @Composable
    fun RadioChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        icon: ImageVector? = null,
        accent: Color? = null,
        enabled: Boolean = true,
        contentDescription: String? = null,
        stateDescription: String? = null,
        accessibilityLabel: String? = null,
        playInteractionSound: Boolean = true,
        shape: Shape? = null,
        respectLookChips: Boolean = false,
        interactionSource: MutableInteractionSource? = null,
        trailingContent: (@Composable RowScope.() -> Unit)? = null,
        leadingContent: (@Composable () -> Unit)? = null,
        onClickLabel: String? = null,
        labelMaxLines: Int = 1,
    )
}

/**
 * Scope for [ThemedRadioChipGroup] extending [FlowRowScope] so callers can mix standard
 * [RadioChip] options with custom selectable children (such as color swatches using
 * `Modifier.audioSelectable(..., role = Role.RadioButton)`) inside the same `SelectableGroup`
 * container.
 */
@LayoutScopeMarker
@Immutable
interface ThemedRadioChipGroupScope :
    FlowRowScope,
    ThemedRadioChipScope

/**
 * Scope for [ThemedRadioChipStrip] and [ThemedRadioChipRow] extending [RowScope] so callers
 * can apply row modifiers such as `Modifier.weight(1f)` on [RadioChip] options.
 */
@LayoutScopeMarker
@Immutable
interface ThemedRadioChipRowScope :
    RowScope,
    ThemedRadioChipScope

/**
 * Scope for item content inside [ThemedRadioChipLazyRow] extending [LazyItemScope].
 */
@LayoutScopeMarker
@Immutable
interface ThemedRadioChipLazyItemScope :
    LazyItemScope,
    ThemedRadioChipScope

/**
 * DSL scope for [ThemedRadioChipLazyRow] exposing lazy item helpers whose item lambdas receive
 * [ThemedRadioChipLazyItemScope].
 */
@LayoutScopeMarker
interface ThemedRadioChipLazyListScope {
    fun item(
        key: Any? = null,
        contentType: Any? = null,
        content: @Composable ThemedRadioChipLazyItemScope.() -> Unit,
    )

    fun <T> items(
        items: List<T>,
        key: ((item: T) -> Any)? = null,
        contentType: (item: T) -> Any? = { null },
        itemContent: @Composable ThemedRadioChipLazyItemScope.(item: T) -> Unit,
    )

    fun <T> itemsIndexed(
        items: List<T>,
        key: ((index: Int, item: T) -> Any)? = null,
        contentType: (index: Int, item: T) -> Any? = { _, _ -> null },
        itemContent: @Composable ThemedRadioChipLazyItemScope.(index: Int, item: T) -> Unit,
    )
}

private object ThemedRadioChipScopeDelegate : ThemedRadioChipScope {
    @Composable
    override fun RadioChip(
        selected: Boolean,
        onClick: () -> Unit,
        label: @Composable () -> Unit,
        modifier: Modifier,
        enabled: Boolean,
        leadingIcon: (@Composable () -> Unit)?,
        shape: Shape?,
        playInteractionSound: Boolean,
        respectLookChips: Boolean,
        compactHairline: Boolean,
        interactionSource: MutableInteractionSource?,
        accent: Color?,
        contentDescription: String?,
        stateDescription: String?,
        accessibilityLabel: String?,
        trailingContent: (@Composable RowScope.() -> Unit)?,
        onClickLabel: String?,
    ) {
        ThemedChip(
            onClick = onClick,
            label = label,
            modifier = Modifier
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .then(modifier),
            selected = selected,
            enabled = enabled,
            leadingIcon = leadingIcon,
            shape = shape,
            playInteractionSound = playInteractionSound,
            respectLookChips = respectLookChips,
            compactHairline = compactHairline,
            interactionSource = interactionSource,
            role = Role.RadioButton,
            accent = accent,
            contentDescription = contentDescription,
            stateDescription = stateDescription,
            accessibilityLabel = accessibilityLabel,
            trailingContent = trailingContent,
            onClickLabel = onClickLabel,
        )
    }

    @Composable
    override fun RadioChip(
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        icon: ImageVector?,
        accent: Color?,
        enabled: Boolean,
        contentDescription: String?,
        stateDescription: String?,
        accessibilityLabel: String?,
        playInteractionSound: Boolean,
        shape: Shape?,
        respectLookChips: Boolean,
        interactionSource: MutableInteractionSource?,
        trailingContent: (@Composable RowScope.() -> Unit)?,
        leadingContent: (@Composable () -> Unit)?,
        onClickLabel: String?,
        labelMaxLines: Int,
    ) {
        ThemedChip(
            label = label,
            onClick = onClick,
            modifier = Modifier
                .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
                .then(modifier),
            icon = icon,
            accent = accent,
            role = Role.RadioButton,
            selected = selected,
            enabled = enabled,
            contentDescription = contentDescription,
            stateDescription = stateDescription,
            accessibilityLabel = accessibilityLabel,
            playInteractionSound = playInteractionSound,
            shape = shape,
            respectLookChips = respectLookChips,
            interactionSource = interactionSource,
            trailingContent = trailingContent,
            leadingContent = leadingContent,
            onClickLabel = onClickLabel,
            labelMaxLines = labelMaxLines,
        )
    }
}

private class ThemedRadioChipGroupScopeImpl(
    private val flowRowScope: FlowRowScope,
) : ThemedRadioChipGroupScope,
    FlowRowScope by flowRowScope,
    ThemedRadioChipScope by ThemedRadioChipScopeDelegate

private class ThemedRadioChipRowScopeImpl(
    private val rowScope: RowScope,
) : ThemedRadioChipRowScope,
    RowScope by rowScope,
    ThemedRadioChipScope by ThemedRadioChipScopeDelegate

private class ThemedRadioChipLazyItemScopeImpl(
    private val lazyItemScope: LazyItemScope,
) : ThemedRadioChipLazyItemScope,
    LazyItemScope by lazyItemScope,
    ThemedRadioChipScope by ThemedRadioChipScopeDelegate

private class ThemedRadioChipLazyListScopeImpl(
    private val lazyListScope: LazyListScope,
) : ThemedRadioChipLazyListScope {
    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable ThemedRadioChipLazyItemScope.() -> Unit,
    ) {
        lazyListScope.item(key = key, contentType = contentType) {
            val scope = remember(this) { ThemedRadioChipLazyItemScopeImpl(this) }
            scope.content()
        }
    }

    override fun <T> items(
        items: List<T>,
        key: ((item: T) -> Any)?,
        contentType: (item: T) -> Any?,
        itemContent: @Composable ThemedRadioChipLazyItemScope.(item: T) -> Unit,
    ) {
        lazyListScope.items(items = items, key = key, contentType = contentType) { item ->
            val scope = remember(this) { ThemedRadioChipLazyItemScopeImpl(this) }
            scope.itemContent(item)
        }
    }

    override fun <T> itemsIndexed(
        items: List<T>,
        key: ((index: Int, item: T) -> Any)?,
        contentType: (index: Int, item: T) -> Any?,
        itemContent: @Composable ThemedRadioChipLazyItemScope.(index: Int, item: T) -> Unit,
    ) {
        lazyListScope.itemsIndexed(items = items, key = key, contentType = contentType) { index, item ->
            val scope = remember(this) { ThemedRadioChipLazyItemScopeImpl(this) }
            scope.itemContent(index, item)
        }
    }
}

/**
 * Shared single-choice radio chip group built on [ThemedFlowActionRow].
 *
 * Attaches [Modifier.selectableGroup] to the wrapping container so TalkBack and Switch Access
 * announce mutually exclusive options as a grouped radio set (WCAG 2.2 SC 1.3.1 & SC 4.1.2).
 * Use [ThemedRadioChipGroupScope.RadioChip] for standard chip options or place custom selectable
 * children (e.g. color swatches with `Modifier.audioSelectable(..., role = Role.RadioButton)`)
 * directly in [content].
 */
@Composable
fun ThemedRadioChipGroup(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 8.dp,
    verticalSpacing: Dp = 6.dp,
    horizontalArrangement: Arrangement.Horizontal? = null,
    itemVerticalAlignment: Alignment.Vertical = Alignment.Top,
    fillMaxWidth: Boolean = true,
    content: @Composable ThemedRadioChipGroupScope.() -> Unit,
) {
    val groupModifier = modifier.selectableGroup()
    if (horizontalArrangement != null) {
        ThemedFlowActionRow(
            modifier = groupModifier,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            horizontalArrangement = horizontalArrangement,
            itemVerticalAlignment = itemVerticalAlignment,
            fillMaxWidth = fillMaxWidth,
        ) {
            val scope = remember(this) { ThemedRadioChipGroupScopeImpl(this) }
            scope.content()
        }
    } else {
        ThemedFlowActionRow(
            modifier = groupModifier,
            horizontalSpacing = horizontalSpacing,
            verticalSpacing = verticalSpacing,
            itemVerticalAlignment = itemVerticalAlignment,
            fillMaxWidth = fillMaxWidth,
        ) {
            val scope = remember(this) { ThemedRadioChipGroupScopeImpl(this) }
            scope.content()
        }
    }
}

/**
 * Shared single-choice horizontal scroll strip built on [LinkpointHorizontalScrollStrip].
 *
 * Attaches [Modifier.selectableGroup] to the scroll container so TalkBack and Switch Access
 * announce horizontally scrolled mutually exclusive options as a grouped radio set
 * (WCAG 2.2 SC 1.3.1 & SC 4.1.2).
 */
@Composable
fun ThemedRadioChipStrip(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable ThemedRadioChipRowScope.() -> Unit,
) {
    LinkpointHorizontalScrollStrip(
        modifier = modifier.selectableGroup(),
        scrollState = scrollState,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
        val scope = remember(this) { ThemedRadioChipRowScopeImpl(this) }
        scope.content()
    }
}

/**
 * Shared single-choice equal-width or inline row built on [Row] with [Modifier.selectableGroup].
 *
 * Exposes [ThemedRadioChipRowScope] (extending [RowScope]) so callers can apply `Modifier.weight(1f)`
 * on [ThemedRadioChipRowScope.RadioChip] options while preserving radio-group semantics
 * (WCAG 2.2 SC 1.3.1 & SC 4.1.2).
 */
@Composable
fun ThemedRadioChipRow(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable ThemedRadioChipRowScope.() -> Unit,
) {
    Row(
        modifier = modifier.selectableGroup(),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
        val scope = remember(this) { ThemedRadioChipRowScopeImpl(this) }
        scope.content()
    }
}

/**
 * Shared single-choice lazy horizontal strip built on [LazyRow] with [Modifier.selectableGroup].
 *
 * Exposes [ThemedRadioChipLazyListScope] so lazily composed mutually exclusive filter chips always
 * sit inside a `SelectableGroup` container and use `Role.RadioButton` (WCAG 2.2 SC 1.3.1 & SC 4.1.2).
 */
@Composable
fun ThemedRadioChipLazyRow(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalSpacing: Dp = LocalLinkpointLook.current.densityTokens.compactSpacing,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(horizontalSpacing),
    verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: ThemedRadioChipLazyListScope.() -> Unit,
) {
    LazyRow(
        modifier = modifier.selectableGroup(),
        state = state,
        contentPadding = contentPadding,
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
    ) {
        ThemedRadioChipLazyListScopeImpl(this).content()
    }
}

/**
 * Shared independent boolean toggle chip requiring an explicit [checked] state.
 *
 * Delegates to [ThemedChip] with `checked = checked` and `role = Role.Checkbox` so both
 * chip-enabled look packs (`FilterChip` + `resolveThemedChipSemanticsModifier`) and chip-disabled
 * hairline packs (`ThemedHairlineChipTab` + `Modifier.audioToggleable`) always expose
 * `Role.Checkbox` and `ToggleableState(checked)` (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedToggleChip(
    checked: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    playInteractionSound: Boolean = true,
    respectLookChips: Boolean = false,
    compactHairline: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    accent: Color? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    ThemedChip(
        onClick = onClick,
        label = label,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        enabled = enabled,
        leadingIcon = leadingIcon,
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        compactHairline = compactHairline,
        interactionSource = interactionSource,
        checked = checked,
        role = Role.Checkbox,
        accent = accent,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        onClickLabel = onClickLabel,
    )
}

/**
 * String-label overload of [ThemedToggleChip] requiring an explicit [checked] state.
 */
@Composable
fun ThemedToggleChip(
    label: String,
    checked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    labelMaxLines: Int = 1,
) {
    ThemedChip(
        label = label,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        icon = icon,
        accent = accent,
        role = Role.Checkbox,
        checked = checked,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        trailingContent = trailingContent,
        leadingContent = leadingContent,
        onClickLabel = onClickLabel,
        labelMaxLines = labelMaxLines,
    )
}

/**
 * Shared stateless one-shot action chip omitting `selected` and `checked` state.
 *
 * Delegates directly to [ThemedChip] with `selected = null`, `checked = null`, and
 * `role = Role.Button` while enforcing [AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT]
 * so TalkBack announces a stateless button without a spurious "not selected" state
 * (WCAG 2.2 SC 4.1.2).
 */
@Composable
fun ThemedActionChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape? = null,
    playInteractionSound: Boolean = true,
    respectLookChips: Boolean = false,
    compactHairline: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    accent: Color? = null,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    onClickLabel: String? = null,
) {
    ThemedChip(
        onClick = onClick,
        label = label,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        selected = null,
        enabled = enabled,
        leadingIcon = leadingIcon,
        shape = shape,
        playInteractionSound = playInteractionSound,
        respectLookChips = respectLookChips,
        compactHairline = compactHairline,
        interactionSource = interactionSource,
        checked = null,
        role = Role.Button,
        accent = accent,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        trailingContent = trailingContent,
        onClickLabel = onClickLabel,
    )
}

/**
 * String-label overload of [ThemedActionChip] for stateless one-shot actions.
 */
@Composable
fun ThemedActionChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Color? = null,
    enabled: Boolean = true,
    contentDescription: String? = null,
    stateDescription: String? = null,
    accessibilityLabel: String? = null,
    playInteractionSound: Boolean = true,
    shape: Shape? = null,
    respectLookChips: Boolean = false,
    interactionSource: MutableInteractionSource? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    labelMaxLines: Int = 1,
) {
    ThemedChip(
        label = label,
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = AccessibleControlsDefaults.MIN_CONTROL_ROW_HEIGHT)
            .then(modifier),
        icon = icon,
        accent = accent,
        role = Role.Button,
        selected = null,
        checked = null,
        enabled = enabled,
        contentDescription = contentDescription,
        stateDescription = stateDescription,
        accessibilityLabel = accessibilityLabel,
        playInteractionSound = playInteractionSound,
        shape = shape,
        respectLookChips = respectLookChips,
        interactionSource = interactionSource,
        trailingContent = trailingContent,
        leadingContent = leadingContent,
        onClickLabel = onClickLabel,
        labelMaxLines = labelMaxLines,
    )
}
