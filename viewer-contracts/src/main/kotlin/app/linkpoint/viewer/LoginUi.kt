package app.linkpoint.viewer

import app.linkpoint.core.login.LoginFailureReason

/** What the login screen shows after an attempt. */
sealed class LoginUi {
    data object Idle : LoginUi()
    data object Working : LoginUi()
    data class NeedsMfa(
        val message: String,
        val rejectedCode: Boolean = false,
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()

    data class Failed(
        val message: String,
        val code: String = "login_failed",
        val typedReason: LoginFailureReason? = null,
    ) : LoginUi()
}
