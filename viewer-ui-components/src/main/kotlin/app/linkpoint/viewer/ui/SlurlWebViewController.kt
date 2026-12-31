package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Stable
class SlurlWebViewController {
    var canGoBack by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    var loadProgress by mutableIntStateOf(0)

    var onGoBack: (() -> Unit)? = null
    var onReload: (() -> Unit)? = null

    fun goBack() {
        if (canGoBack) {
            onGoBack?.invoke()
        }
    }

    fun reload() {
        onReload?.invoke()
    }

    fun onPageStarted(canGoBack: Boolean) {
        this.isLoading = true
        this.loadProgress = 0
        this.canGoBack = canGoBack
    }

    fun onProgressChanged(newProgress: Int, canGoBack: Boolean) {
        val clamped = newProgress.coerceIn(0, 100)
        this.loadProgress = clamped
        this.canGoBack = canGoBack
        if (clamped >= 100) {
            this.isLoading = false
        }
    }

    fun onPageFinished(canGoBack: Boolean) {
        this.isLoading = false
        this.loadProgress = 100
        this.canGoBack = canGoBack
    }

    fun onError() {
        this.isLoading = false
        this.loadProgress = 0
        this.canGoBack = false
    }

    fun reset() {
        this.canGoBack = false
        this.isLoading = false
        this.loadProgress = 0
    }
}

@Composable
fun rememberSlurlWebViewController(): SlurlWebViewController = remember { SlurlWebViewController() }
