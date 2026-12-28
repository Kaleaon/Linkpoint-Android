package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import java.util.UUID

/**
 * Reactive Compose helper evaluating whether RLVa currently permits editing the target object
 * (`@edit=n`, `@edit:<uuid>=add`, and `@editobj:<uuid>=n`).
 */
@Composable
internal fun rememberRlvaAllowsEdit(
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
internal fun BuildStudioRlvaEditBlockedBanner(
    modifier: Modifier = Modifier,
) {
    ThemedInlineStatusBanner(
        message = stringResource(R.string.core_notice_rlva_edit_restricted),
        tone = StatusBadgeTone.WARNING,
        modifier = modifier.testTag("build_rlva_edit_restricted_banner"),
    )
}
