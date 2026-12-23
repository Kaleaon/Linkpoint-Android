package app.linkpoint.viewer

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.tools.PresenceAutoReplyMode
import app.linkpoint.core.tools.PresenceStatus

@Composable
fun PresenceStatus.localizedLabel(): String = stringResource(labelRes())

@Composable
fun PresenceStatus.localizedShortLabel(): String = stringResource(shortLabelRes())

@Composable
fun PresenceAutoReplyMode.localizedLabel(): String = stringResource(labelRes())
