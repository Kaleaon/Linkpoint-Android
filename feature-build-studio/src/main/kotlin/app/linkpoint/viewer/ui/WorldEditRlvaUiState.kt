package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.UUID

/**
 * Reactive Compose helper evaluating whether RLVa currently permits editing the target object
 * (`@edit=n`, `@edit:<uuid>=add`, and `@editobj:<uuid>=n`).
 */
@Composable
fun rememberRlvaAllowsEdit(
    session: ViewerSession,
    rlvaEnabled: Boolean,
    rlvaRestrictions: List<RlvaRestriction>,
    localId: Long? = null,
    objectId: UUID? = null,
): Boolean = remember(session, rlvaEnabled, rlvaRestrictions, localId, objectId) {
    !rlvaEnabled || session.canEditObjectByRlva(
        localId = localId,
        objectId = objectId,
        rlvaEnabled = rlvaEnabled,
    )
}

/**
 * Inline warning banner shown in Build Studio when RLVa `@edit=n` or `@editobj:<uuid>=n`
 * switches the selected object into read-only mode.
 */
@Composable
fun BuildStudioRlvaEditBlockedBanner(
    modifier: Modifier = Modifier,
) {
    ThemedInlineStatusBanner(
        message = viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED),
        tone = StatusBadgeTone.WARNING,
        modifier = modifier.testTag("build_rlva_edit_restricted_banner"),
    )
}
