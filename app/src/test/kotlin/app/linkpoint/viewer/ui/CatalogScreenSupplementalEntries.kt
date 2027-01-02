package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import app.linkpoint.viewer.ui.CatalogScreenRegistry.seedConnectedSessionBaseline

internal fun catalogScreenSupplementalExtendedEntries(): List<CatalogScreenEntry> = listOf(
    CatalogScreenEntry(
        id = "debug_settings",
        displayName = "Debug Settings",
        tier = "android_only",
        composableName = "DebugSettingsScreen",
        primaryRootTag = "debug_settings_screen",
        primaryControlTags = listOf("debug_settings_search_input"),
        splitDestination = NavDestination.MORE,
        setup = { app -> seedConnectedSessionBaseline(app) },
        content = { host -> DebugSettingsScreen(host = host) },
    ),
    CatalogScreenEntry(
        id = "evidence_locker",
        displayName = "Evidence Locker",
        tier = "android_only",
        composableName = "IncidentEvidenceLockerSheet",
        primaryRootTag = "incident_evidence_locker_sheet",
        splitDestination = NavDestination.MORE,
        setup = { app -> seedConnectedSessionBaseline(app) },
        content = { host ->
            IncidentEvidenceLockerSheetBody(
                store = host.incidentEvidenceLockerStore,
                accountScope = "agni:catalog-fixture",
                initialSelectedId = null,
                isSubmitting = false,
                errorMessage = null,
                onClearError = {},
                onCreateNewDraft = { null },
                onSubmitDossier = {},
                onClose = {},
                modifier = Modifier.fillMaxSize(),
            )
        },
    ),
)
