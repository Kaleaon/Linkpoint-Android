package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import java.util.Locale

/** Live state snapshot for a pinned toggle control, including runtime policy overrides. */
data class QuickPrefsToggleState(
    val checked: Boolean,
    val enabled: Boolean = true,
    val summary: String? = null,
    val badgeLabel: String? = null,
)

/** Optional live runtime policy annotations for a pinned slider control. */
data class QuickPrefsControlPolicyState(
    val effectiveValueLabel: String? = null,
    val summary: String? = null,
    val badgeLabel: String? = null,
)

/** Live state snapshot for a pinned segmented-choice control, including runtime policy overrides. */
data class QuickPrefsChoiceState(
    val selectedId: String,
    val enabled: Boolean = true,
    val summary: String? = null,
    val badgeLabel: String? = null,
    val isOptionEnabled: ((String) -> Boolean)? = null,
)

/** Option metadata for a pinned segmented-choice control. */
data class QuickPrefsChoiceOption(
    val id: String,
    @param:StringRes val labelRes: Int = 0,
    val label: String? = null,
)

/** Control type and live [ViewerHost] binding for a [QuickPrefsCatalogEntry]. */
sealed interface QuickPrefsControlSpec {
    data class Toggle(
        val readState: @Composable (ViewerHost) -> QuickPrefsToggleState,
        val write: (ViewerHost, Boolean) -> Unit,
    ) : QuickPrefsControlSpec

    data class Slider(
        val defaultMin: Float,
        val defaultMax: Float,
        val defaultStep: Float,
        val unit: SliderValueUnit,
        val readValue: @Composable (ViewerHost) -> Float,
        val writeValue: (ViewerHost, Float) -> Unit,
        val valueFormatter: (Float, Locale) -> String,
        val rangeFormatter: (Float, Float, Locale) -> String,
        val readPolicyState: (@Composable (ViewerHost, Float, GraphicsControlCapabilities, AdaptiveFrameGovernor.BudgetSnapshot, Locale) -> QuickPrefsControlPolicyState)? = null,
    ) : QuickPrefsControlSpec

    data class SegmentedChoice(
        val options: List<QuickPrefsChoiceOption>,
        val readSelectedId: @Composable (ViewerHost) -> String = { "" },
        val writeSelectedId: (ViewerHost, String) -> Unit,
        val readState: (@Composable (ViewerHost) -> QuickPrefsChoiceState)? = null,
    ) : QuickPrefsControlSpec
}

/**
 * Curated, fail-closed catalog entry mapping a safe [PrefsKeyRegistry] key to localized metadata
 * and live [ViewerHost] getters/setters.
 */
data class QuickPrefsCatalogEntry(
    val prefKey: String,
    val category: SettingsCategory,
    @param:StringRes val titleRes: Int,
    val control: QuickPrefsControlSpec,
    val developerOnly: Boolean = false,
)

/**
 * Curated Quick-Prefs control catalog.
 *
 * Security invariant: every entry is validated against [PrefsKeyRegistry.isExcludedKey] and
 * [PrefsKeyRegistry.resolve] so keys in `EXCLUDED_EXACT_KEYS`, `EXCLUDED_PREFIXES`, or unmapped
 * internal preferences can never be exposed or pinned.
 */
object QuickPrefsCatalog {

    val entries: List<QuickPrefsCatalogEntry> = buildCatalogEntries().filter { entry ->
        !PrefsKeyRegistry.isExcludedKey(entry.prefKey) &&
            PrefsKeyRegistry.resolve(entry.prefKey) != null
    }

    private val byPrefKey: Map<String, QuickPrefsCatalogEntry> = entries.associateBy { it.prefKey }

    val validPrefKeys: Set<String> = byPrefKey.keys

    val developerOnlyPrefKeys: List<String> = entries
        .filter { it.developerOnly }
        .map { it.prefKey }

    fun findByPrefKey(prefKey: String): QuickPrefsCatalogEntry? = byPrefKey[prefKey.trim()]

    fun isVisible(
        entry: QuickPrefsCatalogEntry,
        developerModeEnabled: Boolean,
    ): Boolean = !entry.developerOnly || developerModeEnabled

    fun visibleEntries(developerModeEnabled: Boolean): List<QuickPrefsCatalogEntry> = entries.filter { entry ->
        isVisible(entry, developerModeEnabled)
    }

    fun visiblePinnedControls(
        pinnedControls: List<QuickPrefsPinnedControl>,
        developerModeEnabled: Boolean,
    ): List<Pair<QuickPrefsPinnedControl, QuickPrefsCatalogEntry>> = pinnedControls.mapNotNull { pinned ->
        findByPrefKey(pinned.prefKey)
            ?.takeIf { entry -> isVisible(entry, developerModeEnabled) }
            ?.let { entry -> pinned to entry }
    }

    @Composable
    fun controlTypeSummary(
        entry: QuickPrefsCatalogEntry,
        pinned: QuickPrefsPinnedControl? = null,
    ): String = when (val spec = entry.control) {
        is QuickPrefsControlSpec.Toggle -> stringResource(R.string.world_quick_prefs_catalog_type_toggle)

        is QuickPrefsControlSpec.SegmentedChoice -> stringResource(R.string.world_quick_prefs_catalog_type_choice)

        is QuickPrefsControlSpec.Slider -> {
            val bounds = pinned?.resolveSliderBounds(
                defaultMin = spec.defaultMin,
                defaultMax = spec.defaultMax,
                defaultStep = spec.defaultStep,
            )
            val min = bounds?.min ?: spec.defaultMin
            val max = bounds?.max ?: spec.defaultMax
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            stringResource(
                R.string.world_quick_prefs_catalog_type_slider_range,
                spec.rangeFormatter(min, max, activeLocale),
            )
        }
    }

    private fun buildCatalogEntries(): List<QuickPrefsCatalogEntry> = buildGraphicsAndPhototoolsCatalogEntries() +
        buildAppearanceUiAndControlsCatalogEntries() +
        buildConnectivityAndSystemCatalogEntries()
}

internal fun quickPrefsCatalogEntry(
    prefKey: String,
    @StringRes titleRes: Int,
    control: QuickPrefsControlSpec,
    developerOnly: Boolean = false,
): QuickPrefsCatalogEntry {
    val resolvedCategory = PrefsKeyRegistry.resolve(prefKey)?.category ?: SettingsCategory.APPEARANCE_UI
    return QuickPrefsCatalogEntry(
        prefKey = prefKey,
        category = resolvedCategory,
        titleRes = titleRes,
        control = control,
        developerOnly = developerOnly,
    )
}

internal fun quickPrefsSimpleToggle(
    read: @Composable (ViewerHost) -> Boolean,
    write: (ViewerHost, Boolean) -> Unit,
): QuickPrefsControlSpec.Toggle = QuickPrefsControlSpec.Toggle(
    readState = { host -> QuickPrefsToggleState(checked = read(host)) },
    write = write,
)
