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
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout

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

    val previewScrollState = rememberScrollState()
    val controlsScrollState = rememberScrollState()
    val singleColumnScrollState = rememberScrollState()

    val currentHeaderContent = rememberUpdatedState(headerContent)
    val movableHeader = remember {
        movableContentOf {
            currentHeaderContent.value()
        }
    }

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

    MovableTwoPaneLayout(
        primaryContent = { paneMod ->
            Column(
                modifier = paneMod,
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                previewImageContent()
            }
        },
        secondaryContent = { paneMod ->
            Column(
                modifier = paneMod,
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                controlsContent()
            }
        },
        layoutKey = twoColumn,
    ) { movablePreview, movableControls ->
        if (twoColumn) {
            Column(
                modifier = sheetContainerModifier
                    .padding(horizontal = sectionSpacing, vertical = cardPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                movableHeader()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("snapshot_preview_two_column_row"),
                    horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    movablePreview(
                        Modifier
                            .weight(1f)
                            .verticalScroll(previewScrollState)
                            .testTag("snapshot_preview_preview_pane"),
                    )
                    movableControls(
                        Modifier
                            .weight(1f)
                            .verticalScroll(controlsScrollState)
                            .testTag("snapshot_preview_controls_pane"),
                    )
                }
            }
        } else {
            Column(
                modifier = sheetContainerModifier
                    .verticalScroll(singleColumnScrollState)
                    .padding(horizontal = sectionSpacing, vertical = cardPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                movableHeader()
                movablePreview(Modifier.fillMaxWidth())
                movableControls(Modifier.fillMaxWidth())
            }
        }
    }
}
