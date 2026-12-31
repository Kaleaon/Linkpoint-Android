package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.linkpoint.core.tools.LovenseConfig

@Stable
internal class SettingsScreenState(
    lovenseHostTextState: MutableState<String>,
    lovenseHttpPortTextState: MutableState<String>,
    lovenseHttpsPortTextState: MutableState<String>,
    lovenseFeedbackState: MutableState<String?>,
    lovenseBusyState: MutableState<Boolean>,
    showLovenseControlState: MutableState<Boolean>,
    showRlvaAuditState: MutableState<Boolean>,
    rlvaTrustedOwnerInputState: MutableState<String>,
    rlvaTrustedOwnerInvalidState: MutableState<Boolean>,
    searchQueryState: MutableState<String>,
    selectedCategoryNameState: MutableState<String?>,
    manualExpandedOverridesState: MutableState<Map<String, Boolean>>,
) {
    var lovenseHostText by lovenseHostTextState
    var lovenseHttpPortText by lovenseHttpPortTextState
    var lovenseHttpsPortText by lovenseHttpsPortTextState
    var lovenseFeedback by lovenseFeedbackState
    var lovenseBusy by lovenseBusyState
    var showLovenseControl by showLovenseControlState
    var showRlvaAudit by showRlvaAuditState
    var rlvaTrustedOwnerInput by rlvaTrustedOwnerInputState
    var rlvaTrustedOwnerInvalid by rlvaTrustedOwnerInvalidState
    var searchQuery by searchQueryState
    var selectedCategoryName by selectedCategoryNameState
    var manualExpandedOverrides by manualExpandedOverridesState

    val selectedCategory: SettingsPanelCategory?
        get() = selectedCategoryName?.let { name ->
            SettingsPanelCategory.entries.firstOrNull { it.name == name }
        }

    fun isPanelExpanded(descriptor: SettingsPanelDescriptor): Boolean = isSettingsPanelExpanded(
        descriptor = descriptor,
        selectedCategory = selectedCategory,
        searchQuery = searchQuery,
        manualOverrides = manualExpandedOverrides,
    )

    fun togglePanelExpanded(descriptor: SettingsPanelDescriptor) {
        if (!descriptor.collapsible) return
        val currentlyExpanded = isPanelExpanded(descriptor)
        manualExpandedOverrides = manualExpandedOverrides + (descriptor.key to !currentlyExpanded)
    }
}

@Composable
internal fun rememberSettingsScreenState(
    lovenseConfig: LovenseConfig,
): SettingsScreenState {
    val lovenseHostTextState = rememberSaveable(lovenseConfig.host) { mutableStateOf(lovenseConfig.host) }
    val lovenseHttpPortTextState = rememberSaveable(lovenseConfig.httpPort) { mutableStateOf(lovenseConfig.httpPort.toString()) }
    val lovenseHttpsPortTextState = rememberSaveable(lovenseConfig.httpsPort) { mutableStateOf(lovenseConfig.httpsPort.toString()) }
    val lovenseFeedbackState = remember { mutableStateOf<String?>(null) }
    val lovenseBusyState = remember { mutableStateOf(false) }
    val showLovenseControlState = remember { mutableStateOf(false) }
    val showRlvaAuditState = remember { mutableStateOf(false) }
    val rlvaTrustedOwnerInputState = rememberSaveable { mutableStateOf("") }
    val rlvaTrustedOwnerInvalidState = remember { mutableStateOf(false) }
    val searchQueryState = rememberSaveable { mutableStateOf("") }
    val selectedCategoryNameState = rememberSaveable { mutableStateOf<String?>(null) }
    val manualExpandedOverridesState = rememberSaveable(
        stateSaver = listSaver(
            save = { map -> map.entries.map { (k, v) -> "$k=${if (v) "1" else "0"}" } },
            restore = { saved ->
                buildMap {
                    for (entry in saved) {
                        val idx = entry.lastIndexOf('=')
                        if (idx > 0) {
                            this[entry.substring(0, idx)] = entry.substring(idx + 1) == "1"
                        }
                    }
                }
            },
        ),
    ) {
        mutableStateOf(emptyMap<String, Boolean>())
    }

    return remember(
        lovenseHostTextState,
        lovenseHttpPortTextState,
        lovenseHttpsPortTextState,
    ) {
        SettingsScreenState(
            lovenseHostTextState = lovenseHostTextState,
            lovenseHttpPortTextState = lovenseHttpPortTextState,
            lovenseHttpsPortTextState = lovenseHttpsPortTextState,
            lovenseFeedbackState = lovenseFeedbackState,
            lovenseBusyState = lovenseBusyState,
            showLovenseControlState = showLovenseControlState,
            showRlvaAuditState = showRlvaAuditState,
            rlvaTrustedOwnerInputState = rlvaTrustedOwnerInputState,
            rlvaTrustedOwnerInvalidState = rlvaTrustedOwnerInvalidState,
            searchQueryState = searchQueryState,
            selectedCategoryNameState = selectedCategoryNameState,
            manualExpandedOverridesState = manualExpandedOverridesState,
        )
    }
}
