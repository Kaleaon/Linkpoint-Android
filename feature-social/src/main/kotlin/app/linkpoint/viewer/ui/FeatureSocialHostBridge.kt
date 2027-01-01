package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable

/**
 * Host bridge supplying cross-feature sheets to `:feature-social`
 * (such as the chat translation target-language picker sheet).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to no-op
 * composables in standalone `:feature-social` unit tests.
 */
object FeatureSocialHostBridge {
    interface Modals {
        @Composable
        fun TranslationTargetLanguageSheet(
            selectedCode: String,
            onSelect: (String) -> Unit,
            onDismiss: () -> Unit,
            title: String? = null,
            followsAppLanguage: Boolean = false,
            onSelectFollowAppLanguage: (() -> Unit)? = null,
        ) {
        }
    }

    private object NoOpModals : Modals

    @Volatile
    var modals: Modals = NoOpModals
        private set

    fun install(modals: Modals) {
        this.modals = modals
    }
}
