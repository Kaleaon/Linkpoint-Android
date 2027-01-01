package app.linkpoint.viewer.host

import androidx.compose.runtime.Composable
import app.linkpoint.viewer.ui.FeatureSocialHostBridge
import app.linkpoint.viewer.ui.TranslationTargetLanguageSheet as FeatureTranslationTargetLanguageSheet

internal object AppFeatureSocialHostBridge {
    fun install() {
        FeatureSocialHostBridge.install(
            object : FeatureSocialHostBridge.Modals {
                @Composable
                override fun TranslationTargetLanguageSheet(
                    selectedCode: String,
                    onSelect: (String) -> Unit,
                    onDismiss: () -> Unit,
                    title: String?,
                    followsAppLanguage: Boolean,
                    onSelectFollowAppLanguage: (() -> Unit)?,
                ) {
                    FeatureTranslationTargetLanguageSheet(
                        selectedCode = selectedCode,
                        onSelect = onSelect,
                        onDismiss = onDismiss,
                        title = title,
                        followsAppLanguage = followsAppLanguage,
                        onSelectFollowAppLanguage = onSelectFollowAppLanguage,
                    )
                }
            },
        )
    }
}
