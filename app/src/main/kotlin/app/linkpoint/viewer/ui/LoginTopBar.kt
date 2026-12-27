package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant

@Composable
internal fun LoginTopBar(
    host: ViewerHost,
    maxWidth: Dp,
    wrapTopBar: Boolean,
    paletteKey: String,
    layoutKey: String,
    appLanguageTag: String,
    onOpenLanguagePicker: () -> Unit,
    onOpenSound: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val proxyConfig by host.proxyConfig.collectAsStateWithLifecycle()
    var showProxySheet by rememberSaveable { mutableStateOf(false) }
    val topBarModifier = Modifier
        .widthIn(max = maxWidth)
        .fillMaxWidth()
        .testTag("login_top_bar")
    val masterMuteButton: @Composable () -> Unit = {
        MasterAudioMuteButton(
            muted = audioSettings.masterMuted,
            onToggle = host::toggleMasterMute,
            modifier = Modifier.testTag("login_master_mute_button"),
        )
    }
    val configuration = LocalConfiguration.current
    val systemLocale = remember(context, configuration) {
        AppLocaleController.resolveSystemLocale(context)
    }
    val activeLanguage = remember(appLanguageTag, systemLocale) {
        AppLanguages.resolveActive(appLanguageTag, systemLocale)
    }
    val languagePillCode = remember(appLanguageTag, systemLocale) {
        AppLanguages.pillCode(appLanguageTag, systemLocale)
    }
    val languageButtonCd = stringResource(R.string.shell_login_language_cd, activeLanguage.nativeName)
    val languageButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = onOpenLanguagePicker,
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = LocalLinkpointLook.current.densityTokens.cardContentPadding,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .semantics { contentDescription = languageButtonCd }
                .testTag("login_language_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Locale,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = languagePillCode,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
    val soundButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = onOpenSound,
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = LocalLinkpointLook.current.densityTokens.cardContentPadding,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("login_sound_button"),
        ) {
            Icon(LinkpointIcons.Media.VolumeOn, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.shell_login_sound),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
    val appearanceButton: @Composable (Modifier) -> Unit = { btnMod ->
        ThemedButton(
            onClick = onOpenAppearance,
            contentPadding = LocalLinkpointLook.current.densityTokens.cardContentPadding,
            modifier = btnMod
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_appearance_button"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Icon(LinkpointIcons.System.ThemeStudio, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${LayoutPacks.byKey(layoutKey).localizedName()} · ${Palettes.byKey(paletteKey).localizedName()}",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val proxyButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = { showProxySheet = true },
            variant = if (proxyConfig.isAnyProxyEnabled) {
                ThemedButtonVariant.TONAL
            } else {
                ThemedButtonVariant.OUTLINED
            },
            contentPadding = LocalLinkpointLook.current.densityTokens.cardContentPadding,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("login_proxy_button")
                .semantics { selected = proxyConfig.isAnyProxyEnabled },
        ) {
            Icon(
                imageVector = LinkpointIcons.World.GridNetwork,
                contentDescription = null,
                tint = if (proxyConfig.isAnyProxyEnabled) cs.primary else cs.onSurface,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.shell_login_proxy),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
    val settingsButton: @Composable () -> Unit = {
        ThemedButton(
            onClick = onOpenSettings,
            contentPadding = LocalLinkpointLook.current.densityTokens.cardContentPadding,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("login_settings_button"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(LinkpointIcons.Nav.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.shell_login_settings),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
    // Six chips need ~640dp single-row; below that the weighted
    // appearance chip collapses under the 48dp touch minimum.
    if (wrapTopBar || shouldWrapLoginTopBar(containerWidth = maxWidth)) {
        FlowRow(
            modifier = topBarModifier,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            masterMuteButton()
            languageButton()
            soundButton()
            appearanceButton(Modifier)
            proxyButton()
            settingsButton()
        }
    } else {
        Row(
            modifier = topBarModifier,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            masterMuteButton()
            languageButton()
            soundButton()
            appearanceButton(Modifier.weight(1f, fill = false))
            proxyButton()
            settingsButton()
        }
    }
    if (showProxySheet) {
        ProxySettingsSheet(
            host = host,
            onDismiss = { showProxySheet = false },
        )
    }
}
