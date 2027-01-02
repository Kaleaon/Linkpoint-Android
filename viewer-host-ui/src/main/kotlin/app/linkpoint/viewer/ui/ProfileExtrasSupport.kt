package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Public Second Life / OpenSim resident payment info verification status decoded from profile flags. */
enum class ProfilePaymentInfoStatus {
    NO_PAYMENT_INFO,
    PAYMENT_INFO_ON_FILE,
    PAYMENT_INFO_USED,
}

/** Standard Second Life / OpenSim profile and classified bitflags. */
object ProfileFlagBits {
    const val ALLOW_PUBLISH: Long = 0x01L
    const val MATURE_PUBLISH: Long = 0x02L
    const val AVATAR_IDENTIFIED: Long = 0x04L
    const val AVATAR_TRANSACTED: Long = 0x08L
    const val ONLINE: Long = 0x10L

    const val CLASSIFIED_MATURE: Int = 0x02
    const val CLASSIFIED_AUTO_RENEW: Int = 0x20

    /**
     * Decodes public resident payment info status from raw profile [flags], matching official
     * Second Life viewer precedence (`AVATAR_TRANSACTED` over `AVATAR_IDENTIFIED`).
     */
    fun decodePaymentInfoStatus(flags: Long): ProfilePaymentInfoStatus = when {
        (flags and AVATAR_TRANSACTED) != 0L -> ProfilePaymentInfoStatus.PAYMENT_INFO_USED
        (flags and AVATAR_IDENTIFIED) != 0L -> ProfilePaymentInfoStatus.PAYMENT_INFO_ON_FILE
        else -> ProfilePaymentInfoStatus.NO_PAYMENT_INFO
    }
}

/** Standard Second Life / OpenSim classified directory categories (1..9). */
enum class ClassifiedCategory(val id: Int, val label: String, @param:StringRes val labelRes: Int) {
    SHOPPING(1, "Shopping", labelRes = ViewerResourceBridge.stringResByName("enum_classified_category_shopping", "Shopping")),
    LAND_RENTAL(2, "Land Rental", labelRes = UiComponentsR.string.enum_classified_category_land_rental),
    PROPERTY_RENTAL(3, "Property Rental", labelRes = UiComponentsR.string.enum_classified_category_property_rental),
    SPECIAL_ATTRACTION(4, "Special Attraction", labelRes = UiComponentsR.string.enum_classified_category_special_attraction),
    NEW_PRODUCTS(5, "New Products", labelRes = UiComponentsR.string.enum_classified_category_new_products),
    EMPLOYMENT(6, "Employment", labelRes = UiComponentsR.string.enum_classified_category_employment),
    WANTED(7, "Wanted", labelRes = UiComponentsR.string.enum_classified_category_wanted),
    SERVICE(8, "Service", labelRes = ViewerResourceBridge.stringResByName("enum_classified_category_service", "Service")),
    PERSONAL(9, "Personal", labelRes = ViewerResourceBridge.stringResByName("enum_classified_category_personal", "Personal")),
    ;

    companion object {
        fun fromId(id: Int): ClassifiedCategory = entries.firstOrNull { it.id == id } ?: SHOPPING
    }
}

/** Parses an optional UUID string; returns `Result.success(null)` when blank, zero-UUID, or a BoM sentinel. */
fun parseOptionalUuid(raw: String): Result<UUID?> {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return Result.success(null)
    return runCatching {
        val parsed = UUID.fromString(trimmed)
        parsed.takeUnless { it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it) }
    }
}

/** Validates and normalizes an external web URL to safe `http://` or `https://` schemes only. */
fun parseSafeHttpUri(raw: String): Uri? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val normalized = if (
        trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else if (!trimmed.contains("://") && trimmed.contains('.')) {
        "https://$trimmed"
    } else {
        return null
    }
    val uri = runCatching { normalized.toUri() }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    return if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) uri else null
}

/** Converts Second Life global coordinates into local region coordinates `(0..255, 0..255, z)`. */
fun globalToLocalCoords(posGlobalX: Double, posGlobalY: Double, posGlobalZ: Double): Triple<Float, Float, Float> {
    val lx = (((posGlobalX % 256.0) + 256.0) % 256.0).toFloat()
    val ly = (((posGlobalY % 256.0) + 256.0) % 256.0).toFloat()
    return Triple(lx, ly, posGlobalZ.toFloat())
}

fun formatGlobalLocation(simName: String, posGlobalX: Double, posGlobalY: Double, posGlobalZ: Double): String {
    val (lx, ly, lz) = globalToLocalCoords(posGlobalX, posGlobalY, posGlobalZ)
    return "$simName (${lx.toInt()}, ${ly.toInt()}, ${lz.toInt()})"
}

fun copyTextToClipboard(context: Context, label: String, text: String): Boolean = runCatching {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return false
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    true
}.getOrDefault(false)

/**
 * Decodes and renders an in-world Second Life texture (profile portrait, First Life photo,
 * or Pick/Classified snapshot) using [ViewerHost.textures], flipping bottom-up GPU rows back
 * to top-down UI orientation off the main thread.
 */
@Composable
fun ProfileTexturePreview(
    host: ViewerHost,
    textureId: UUID?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isAvatarPortrait: Boolean = false,
    previewSize: Dp = 88.dp,
    imageTestTag: String? = null,
    placeholderTestTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val textureViewLocked = rememberRlvaTextureViewLocked(host)
    val validId = textureId?.takeUnless { it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it) }
    val maxDimensionPx = with(LocalDensity.current) { previewSize.roundToPx().coerceAtLeast(1) }
    var imageBitmap by remember(validId, maxDimensionPx, textureViewLocked) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(validId, maxDimensionPx, textureViewLocked) {
        imageBitmap = null
        if (validId == null || textureViewLocked) return@LaunchedEffect
        val decoded = host.textures.awaitTexture(validId) ?: return@LaunchedEffect
        imageBitmap = withContext(Dispatchers.Default) {
            decoded.toUiBitmap(maxDimensionPx)?.asImageBitmap()
        }
    }

    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerHighest,
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val bmp = if (textureViewLocked) null else imageBitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .let { base -> if (imageTestTag != null) base.testTag(imageTestTag) else base },
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(contentCs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when {
                        textureViewLocked -> LinkpointIcons.System.Locked
                        isAvatarPortrait -> LinkpointIcons.Avatar.Profile
                        else -> LinkpointIcons.Inventory.Texture
                    },
                    contentDescription = contentDescription,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .size(28.dp)
                        .let { base -> if (placeholderTestTag != null) base.testTag(placeholderTestTag) else base },
                )
            }
        }
    }
}

fun isProfileBioDirty(
    profile: AvatarProfile?,
    editingBio: Boolean,
    editAbout: String,
    editFlAbout: String,
    editUrl: String,
    editImageId: String,
    editFlImageId: String,
    editAllowPublish: Boolean,
    editMaturePublish: Boolean,
): Boolean = editingBio && (
    editAbout != profile?.about.orEmpty() ||
        editFlAbout != profile?.flAbout.orEmpty() ||
        editUrl != profile?.profileUrl.orEmpty() ||
        editImageId != profile?.imageId?.toString().orEmpty() ||
        editFlImageId != profile?.flImageId?.toString().orEmpty() ||
        editAllowPublish != (profile?.let { (it.flags and ProfileFlagBits.ALLOW_PUBLISH) != 0L } ?: true) ||
        editMaturePublish != (profile?.let { (it.flags and ProfileFlagBits.MATURE_PUBLISH) != 0L } ?: false)
    )

fun isProfileAdDirty(
    showAdForm: Boolean,
    adTitleInput: String,
    adDescInput: String,
    adFeeInput: String,
    adCategory: ClassifiedCategory,
    adAutoRenew: Boolean,
    adMature: Boolean,
    adUseCurrentLoc: Boolean,
    adBaselineTitle: String,
    adBaselineDesc: String,
    adBaselineFee: String,
    adBaselineCategory: ClassifiedCategory,
    adBaselineAutoRenew: Boolean,
    adBaselineMature: Boolean,
    adBaselineUseCurrentLoc: Boolean,
): Boolean = showAdForm && (
    adTitleInput != adBaselineTitle ||
        adDescInput != adBaselineDesc ||
        adFeeInput != adBaselineFee ||
        adCategory != adBaselineCategory ||
        adAutoRenew != adBaselineAutoRenew ||
        adMature != adBaselineMature ||
        adUseCurrentLoc != adBaselineUseCurrentLoc
    )

fun <T> Result<T>.toProfileUserFacingError(
    context: Context,
    @StringRes fallbackResId: Int,
): String {
    val err = exceptionOrNull()
    if (err is CancellationException) throw err
    return err?.toUserFacingError(context, fallbackResId = fallbackResId)
        ?: context.getString(fallbackResId)
}

@Composable
fun ProfileAddFriendActionButton(
    host: ViewerHost,
    id: UUID,
    isConnected: Boolean,
    isFriendOfferSent: Boolean,
    resolvedTitle: String,
    setStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    ThemedButton(
        enabled = isConnected && !isFriendOfferSent,
        onClick = {
            val res = runCatching { host.session.sendFriendRequest(id) }
            if (res.isSuccess) {
                setStatus(context.getString(ViewerResourceBridge.stringResByName("social_profile_status_sent_friend_request", "Sent friend request to %1\$s."), resolvedTitle), false)
            } else {
                setStatus(
                    res.toProfileUserFacingError(context, fallbackResId = ViewerResourceBridge.stringResByName("social_profile_error_send_friend_request", "Could not send friend request.")),
                    true,
                )
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("profile_add_friend_btn"),
        variant = ThemedButtonVariant.OUTLINED,
    ) {
        Icon(
            if (isFriendOfferSent) LinkpointIcons.Status.PresenceAway else LinkpointIcons.Avatar.AddFriend,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
        Text(
            stringResource(
                if (isFriendOfferSent) {
                    ViewerResourceBridge.stringResByName("commerce_grid_search_badge_offered", "Offered")
                } else {
                    ViewerResourceBridge.stringResByName("social_profile_extras_add_friend", "Add Friend")
                },
            ),
        )
    }
}

@Composable
fun <T> ProfileSelectableEntryList(
    state: AsyncLoadState<List<T>>,
    loadingLabel: String,
    emptyMessage: String,
    errorMessage: String,
    testTagPrefix: String,
    isOwnProfile: Boolean,
    deleteContentDescription: String,
    isSelected: (T) -> Boolean,
    itemLabel: (T) -> String,
    itemTestTag: (T) -> String,
    deleteTestTag: (T) -> String,
    onRetry: () -> Unit,
    onSelect: (T) -> Unit,
    onDelete: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    LinkpointAsyncStateContainer(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        loadingLabel = loadingLabel,
        loadingLayout = LinkpointLoadingLayout.Block,
        emptyMessage = emptyMessage,
        errorMessage = errorMessage,
        onRetry = onRetry,
        testTagPrefix = testTagPrefix,
    ) { loadedItems ->
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            for (item in loadedItems) {
                val look = LocalLinkpointLook.current
                val requestedContainerColor = if (isSelected(item)) {
                    cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                } else {
                    cs.surfaceContainerLow
                }
                val resolvedContainerColor = resolveThemedSurfaceContainerColor(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.CARD,
                    containerColor = requestedContainerColor,
                    parentTonalTier = LocalTonalContainerTier.current,
                )
                ThemedSurface(
                    onClick = { onSelect(item) },
                    selected = isSelected(item),
                    role = ThemedSurfaceRole.CARD,
                    containerColor = requestedContainerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { role = Role.Button }
                        .testTag(itemTestTag(item)),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                containerColor = resolvedContainerColor,
                            ),
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            itemLabel(item),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (isOwnProfile) {
                            ThemedIconButton(
                                onClick = { onDelete(item) },
                                modifier = Modifier.testTag(deleteTestTag(item)),
                            ) {
                                Icon(LinkpointIcons.Action.Trash, contentDescription = deleteContentDescription)
                            }
                        }
                    }
                }
            }
        }
    }
}
