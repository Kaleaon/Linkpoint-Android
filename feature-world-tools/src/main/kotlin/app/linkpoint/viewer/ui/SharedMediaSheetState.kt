package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ObservedObjectMediaState
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.flow.flowOf
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Collects the scoped reactive [ObservedObjectMediaState] for a [SharedMediaSheet] target face,
 * seeding the initial composition frame synchronously from [ViewerSession] so worn HUD ownership
 * and live media state are immediately available without waiting for a coroutine tick.
 */
@Composable
fun rememberObservedSharedMediaState(
    session: ViewerSession,
    targetId: UUID?,
    activeFaceIndex: Int,
    fallbackObj: SimObject,
    isHud: Boolean,
): State<ObservedObjectMediaState> {
    val initialObserved = remember(session, targetId, activeFaceIndex, fallbackObj, isHud) {
        val live = targetId?.let { session.scene.findByFullId(it) }
        val effective = live ?: fallbackObj
        val props = targetId?.let { session.objectProperties.value[it] }
            ?: session.objectPropertiesFor(effective.localId, targetId)
        val (owner, groupMember) = session.mediaActorRelationFor(
            obj = effective,
            fullId = targetId,
            assumeWornHudOwner = isHud,
        )
        ObservedObjectMediaState(
            obj = live,
            impl = targetId?.let { session.mediaImplFor(it, activeFaceIndex) },
            properties = props,
            isOwner = owner,
            isGroupMember = groupMember,
        )
    }
    val flow = remember(session, targetId, activeFaceIndex, fallbackObj, isHud) {
        targetId?.let { id ->
            session.observeObjectMediaState(
                objectId = id,
                faceIndex = activeFaceIndex,
                fallbackObj = fallbackObj,
                assumeWornHudOwner = isHud,
            )
        } ?: flowOf(initialObserved)
    }
    return flow.collectAsStateWithLifecycle(initialValue = initialObserved)
}

@Composable
fun SharedMediaAddressBar(
    canNavigate: Boolean,
    activeUrl: String,
    urlInput: String,
    onUrlInputChange: (String) -> Unit,
    onUrlFocusChanged: (Boolean) -> Unit,
    onReload: () -> Unit,
    onNavigate: (String) -> Unit,
    worldInput: WorldInputController,
) {
    val cs = MaterialTheme.colorScheme
    // Address Row
    val isHttps = activeUrl.startsWith("https://", ignoreCase = true)
    val urlLabel = stringResource(ViewerResourceBridge.stringResByName("world_shared_media_url_label", "Media URL"))
    if (canNavigate) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("shared_media_address_bar"),
        ) {
            ThemedTextField(
                value = urlInput,
                onValueChange = onUrlInputChange,
                singleLine = true,
                label = { Text(urlLabel) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.world_shared_media_url_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = if (isHttps) LinkpointIcons.System.Locked else LinkpointIcons.World.PublicGlobe,
                        contentDescription = if (isHttps) "HTTPS" else "URL",
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    ThemedIconButton(
                        onClick = onReload,
                        enabled = activeUrl.isNotBlank(),
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("shared_media_reload"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_shared_media_reload_cd),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = { onNavigate(urlInput) },
                    onDone = { onNavigate(urlInput) },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { onUrlFocusChanged(it.isFocused) }
                    .worldTextInputFocus(worldInput)
                    .testTag("shared_media_url_input"),
            )
        }
    } else {
        val look = LocalLinkpointLook.current
        val displayUrl = SharedMediaLogic.formatDisplayUrl(activeUrl)
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            shape = look.cardShape,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("shared_media_address_bar"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LocalLinkpointDensity.current.screenPadding,
                        end = LocalLinkpointDensity.current.compactSpacing,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (isHttps) LinkpointIcons.System.Locked else LinkpointIcons.World.PublicGlobe,
                    contentDescription = if (isHttps) "HTTPS" else "URL",
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(
                    text = displayUrl,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                        .semantics {
                            contentDescription = "$urlLabel: $displayUrl"
                        }
                        .testTag("shared_media_url_readonly"),
                )
                ThemedIconButton(
                    onClick = onReload,
                    enabled = activeUrl.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shared_media_reload"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_shared_media_reload_cd),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
