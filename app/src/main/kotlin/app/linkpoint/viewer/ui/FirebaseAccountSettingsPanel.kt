package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.firebase.FirebaseAccountError
import app.linkpoint.viewer.firebase.FirebaseAccountRepository
import app.linkpoint.viewer.firebase.FirebaseAccountResult
import app.linkpoint.viewer.firebase.LinkpointFirebaseAccountRepository
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.requestFocusSafely
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Settings panel for the Linkpoint account (Firebase Authentication +
 * Firestore profile), separate from Second Life / OpenSim grid logins.
 */
@Composable
internal fun FirebaseAccountSettingsPanel(
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: (() -> Unit)?,
    collapseToggleTestTag: String?,
    repository: FirebaseAccountRepository? = null,
) {
    val context = LocalContext.current
    val accountRepository = remember(repository, context) {
        repository ?: LinkpointFirebaseAccountRepository.create(context)
    }
    val authState = remember(accountRepository) { accountRepository.authState() }
    val user by authState.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val passwordFocusRequester = remember { FocusRequester() }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<FirebaseAccountError?>(null) }

    fun run(block: suspend () -> FirebaseAccountResult) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = block()) {
                    is FirebaseAccountResult.Success -> password = ""
                    is FirebaseAccountResult.Failure -> error = result.error
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = FirebaseAccountError.UNKNOWN
            } finally {
                busy = false
            }
        }
    }

    ThemedToolPanel(
        title = stringResource(R.string.firebase_account_title),
        subtitle = stringResource(R.string.firebase_account_subtitle),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_firebase_account_panel"),
    ) {
        val signedInUser = user
        if (!accountRepository.isConfigured) {
            Text(
                text = stringResource(R.string.firebase_account_not_configured),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("settings_firebase_account_not_configured"),
            )
        } else if (signedInUser != null) {
            ThemedInlineStatusBanner(
                message = stringResource(
                    R.string.firebase_account_signed_in_as,
                    signedInUser.email ?: signedInUser.uid,
                ),
                tone = StatusBadgeTone.POSITIVE,
                icon = LinkpointIcons.Status.CheckCircle,
                modifier = Modifier.testTag("settings_firebase_account_signed_in"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedButton(
                onClick = {
                    if (!busy) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                accountRepository.signOut()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = FirebaseAccountError.UNKNOWN
                            } finally {
                                password = ""
                                busy = false
                            }
                        }
                    }
                },
                variant = ThemedButtonVariant.TONAL,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_firebase_account_sign_out"),
            ) {
                Text(stringResource(R.string.firebase_account_sign_out_action))
            }
        } else {
            val emailErrorMessage = if (error == FirebaseAccountError.INVALID_EMAIL) {
                stringResource(R.string.firebase_account_error_invalid_email)
            } else {
                null
            }
            val passwordErrorMessage = if (error == FirebaseAccountError.WEAK_PASSWORD) {
                stringResource(R.string.firebase_account_error_weak_password)
            } else {
                null
            }
            ThemedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text(stringResource(R.string.firebase_account_email_label)) },
                isError = emailErrorMessage != null,
                errorMessage = emailErrorMessage,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = passwordFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_firebase_account_email"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.firebase_account_password_label)) },
                isError = passwordErrorMessage != null,
                errorMessage = passwordErrorMessage,
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        if (!busy && email.isNotBlank() && password.isNotBlank()) {
                            run { accountRepository.signInWithEmail(email, password) }
                        }
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(passwordFocusRequester)
                    .testTag("settings_firebase_account_password"),
            )
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedButton(
                onClick = { run { accountRepository.signInWithEmail(email, password) } },
                variant = ThemedButtonVariant.TONAL,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_firebase_account_sign_in"),
            ) {
                Text(stringResource(R.string.firebase_account_sign_in_action))
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedButton(
                onClick = { run { accountRepository.createAccountWithEmail(email, password) } },
                variant = ThemedButtonVariant.TONAL,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_firebase_account_create"),
            ) {
                Text(stringResource(R.string.firebase_account_create_action))
            }
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedButton(
                onClick = { run { accountRepository.signInWithGoogle(context) } },
                variant = ThemedButtonVariant.TONAL,
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_firebase_account_google"),
            ) {
                Text(stringResource(R.string.firebase_account_google_action))
            }
        }
        error?.let { failure ->
            Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
            ThemedInlineStatusBanner(
                message = stringResource(
                    when (failure) {
                        FirebaseAccountError.NOT_CONFIGURED ->
                            R.string.firebase_account_not_configured

                        FirebaseAccountError.INVALID_EMAIL ->
                            R.string.firebase_account_error_invalid_email

                        FirebaseAccountError.WEAK_PASSWORD ->
                            R.string.firebase_account_error_weak_password

                        FirebaseAccountError.CANCELLED ->
                            R.string.firebase_account_error_cancelled

                        FirebaseAccountError.UNKNOWN ->
                            R.string.firebase_account_error_generic
                    },
                ),
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier.testTag("settings_firebase_account_error"),
            )
        }
    }
}
