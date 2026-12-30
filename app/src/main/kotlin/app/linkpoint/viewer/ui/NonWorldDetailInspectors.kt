package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import java.util.UUID

@Immutable
internal data class DetailFolderHydrationState(
    val isLoaded: Boolean,
    val isLoading: Boolean,
    val errorMessage: String?,
    val retry: () -> Unit,
)

@Composable
internal fun rememberDetailFolderHydration(
    host: ViewerHost,
    folderId: UUID?,
    fallbackErrorMessage: String,
): DetailFolderHydrationState {
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val isLoaded = folderId != null && folderId in inv.loaded

    var isLoading by remember(folderId) { mutableStateOf(false) }
    var errorMessage by remember(folderId) { mutableStateOf<String?>(null) }
    var attemptNonce by remember(folderId) { mutableIntStateOf(0) }

    LaunchedEffect(folderId, isLoaded, isConnected, attemptNonce) {
        if (folderId == null || isLoaded) {
            isLoading = false
            errorMessage = null
            return@LaunchedEffect
        }
        if (!isConnected) {
            isLoading = false
            return@LaunchedEffect
        }
        isLoading = true
        errorMessage = null
        try {
            val err = executeInventoryFolderFetch(
                fallbackError = fallbackErrorMessage,
                context = ctx,
            ) {
                host.session.fetchInventoryFolders(listOf(folderId))
            }
            if (err != null && folderId !in host.session.inventory.value.loaded) {
                errorMessage = err
            }
        } finally {
            isLoading = false
        }
    }

    val retry = remember(folderId) {
        {
            if (folderId != null && !isLoading) {
                errorMessage = null
                attemptNonce++
            }
        }
    }

    return DetailFolderHydrationState(
        isLoaded = isLoaded,
        isLoading = isLoading,
        errorMessage = errorMessage,
        retry = retry,
    )
}

@Composable
internal fun DetailMetadataRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val fontScale = currentEffectiveFontScale()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (fontScale >= 1.8f && maxWidth < NARROW_CARD_STACK_MIN_WIDTH) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(0.38f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = value.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.weight(0.62f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun DetailHydratingSkeleton(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll(),
    ) {
        SkeletonDetail(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun DetailEmptySummaryCard(
    message: String,
    metrics: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier
            .fillMaxSize()
            .compactChromeAdaptiveVerticalScroll()
            .testTag("detail_inspector_empty"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedCard(modifier = Modifier.fillMaxWidth()) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
                if (metrics.isNotEmpty()) {
                    ThemedHorizontalDivider()
                    metrics.forEach { (label, value) ->
                        DetailMetadataRow(label = label, value = value)
                    }
                }
            }
        }
    }
}
