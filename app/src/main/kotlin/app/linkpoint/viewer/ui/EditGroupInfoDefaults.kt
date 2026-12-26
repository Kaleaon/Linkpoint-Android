package app.linkpoint.viewer.ui

import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.net.Messages
import java.util.UUID

internal data class EditGroupInfoDefaults(
    val charterKey: String?,
    val charter: String,
    val insigniaKey: UUID?,
    val insigniaText: String,
    val feeKey: Int?,
    val feeText: String,
    val openEnrollmentKey: Boolean?,
    val openEnrollment: Boolean,
    val showInListKey: Boolean?,
    val showInList: Boolean,
    val maturePublishKey: Boolean?,
    val maturePublish: Boolean,
)

internal fun resolveEditGroupInfoDefaults(profile: GroupProfile?): EditGroupInfoDefaults = EditGroupInfoDefaults(
    charterKey = profile?.charter,
    charter = profile?.charter.orEmpty(),
    insigniaKey = profile?.insigniaId,
    insigniaText = profile?.insigniaId?.takeIf { it != Messages.NULL_UUID }?.toString().orEmpty(),
    feeKey = profile?.membershipFee,
    feeText = (profile?.membershipFee ?: 0).toString(),
    openEnrollmentKey = profile?.openEnrollment,
    openEnrollment = profile?.openEnrollment ?: false,
    showInListKey = profile?.showInList,
    showInList = profile?.showInList ?: true,
    maturePublishKey = profile?.maturePublish,
    maturePublish = profile?.maturePublish ?: false,
)
