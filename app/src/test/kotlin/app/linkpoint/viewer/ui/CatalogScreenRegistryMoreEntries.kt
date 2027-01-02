package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier

internal fun evidenceLockerCatalogEntry(): CatalogScreenEntry = CatalogScreenEntry(
    id = "evidence_locker",
    displayName = "Evidence Locker",
    tier = "android_only",
    composableName = "IncidentEvidenceLockerSheet",
    primaryRootTag = "incident_evidence_locker_sheet",
    splitDestination = NavDestination.MORE,
    setup = { app -> CatalogScreenRegistry.seedConnectedSessionBaseline(app) },
    content = { host ->
        IncidentEvidenceLockerSheetBody(
            store = host.incidentEvidenceLockerStore,
            accountScope = "catalog_fixture",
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
)

internal fun reportAbuseCatalogEntry(): CatalogScreenEntry = CatalogScreenEntry(
    id = "report_abuse",
    displayName = "Report Abuse",
    tier = "android_only",
    composableName = "ReportAbuseMoreRoute",
    primaryRootTag = "report_abuse_screen_content",
    splitDestination = NavDestination.MORE,
    setup = { app -> CatalogScreenRegistry.seedConnectedSessionBaseline(app) },
    content = { host -> ReportAbuseMoreRoute(host = host) },
)
