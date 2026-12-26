package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec

@Composable
internal fun SnapshotPreviewStudioLayout(
    adaptiveSpec: AdaptiveSheetSpec,
    headerContent: @Composable () -> Unit,
    previewImageContent: @Composable () -> Unit,
    controlsContent: @Composable () -> Unit,
) {
    val isBottomSheet = adaptiveSpec.presentation == AdaptiveSheetPresentation.BOTTOM_SHEET
    val twoColumn = adaptiveSpec.twoColumn
    val sectionSpacing = LocalLinkpointDensity.current.sectionSpacing
    val cardPadding = LocalLinkpointDensity.current.cardPadding
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

    val sheetContainerModifier = Modifier
        .fillMaxWidth()
        .then(
            if (isBottomSheet) {
                Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            } else {
                Modifier
            },
        )
        .testTag("snapshot_preview_sheet")

    if (twoColumn) {
        Column(
            modifier = sheetContainerModifier
                .padding(horizontal = sectionSpacing, vertical = cardPadding),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            headerContent()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .testTag("snapshot_preview_two_column_row"),
                horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .testTag("snapshot_preview_preview_pane"),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    previewImageContent()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .testTag("snapshot_preview_controls_pane"),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    controlsContent()
                }
            }
        }
    } else {
        Column(
            modifier = sheetContainerModifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = sectionSpacing, vertical = cardPadding),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            headerContent()
            previewImageContent()
            controlsContent()
        }
    }
}
