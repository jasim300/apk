package com.example.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppConfig
import com.example.data.NetworkMonitor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface WebAppEvent {
    data object AutoReconnectReload : WebAppEvent
}

class WebAppViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs =
        application.getSharedPreferences(AppConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private val networkMonitor = NetworkMonitor(application)

    private val initialOnline = networkMonitor.isOnline.value
    private val savedTitle = prefs.getString(AppConfig.KEY_LAST_TITLE, null)

    private val _uiState = MutableStateFlow(
        WebAppUiState(
            currentUrl = AppConfig.HOME_URL,
            displayHost = AppConfig.HOME_HOST,
            pageTitle = savedTitle,
            isLoading = initialOnline,
            hasFinishedInitialLoad = !initialOnline,
            isOnline = initialOnline,
            errorState = if (initialOnline) null else WebErrorState.Offline,
        )
    )
    val uiState: StateFlow<WebAppUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<WebAppEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<WebAppEvent> = _events.asSharedFlow()

    init {
        viewModelScope.launch {
            var previouslyOnline = initialOnline
            networkMonitor.isOnline.collect { online ->
                _uiState.update { current ->
                    val updatedError = when {
                        !online && current.errorState == null && !current.hasFinishedInitialLoad ->
                            WebErrorState.Offline
                        online && current.errorState is WebErrorState.Offline -> null
                        else -> current.errorState
                    }
                    current.copy(isOnline = online, errorState = updatedError)
                }
                if (online && !previouslyOnline) {
                    _events.tryEmit(WebAppEvent.AutoReconnectReload)
                }
                previouslyOnline = online
            }
        }
    }

    fun onPageStarted(url: String?) {
        val safeUrl = url?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: AppConfig.HOME_URL
        _uiState.update { current ->
            current.copy(
                currentUrl = safeUrl,
                displayHost = AppConfig.displayHost(safeUrl),
                isLoading = true,
                errorState = if (current.isOnline) null else WebErrorState.Offline,
            )
        }
    }

    fun onProgressChanged(progress: Int) {
        val clamped = progress.coerceIn(0, 100)
        _uiState.update { current ->
            val finishedInitial = current.hasFinishedInitialLoad || clamped >= 95
            current.copy(
                loadProgress = clamped,
                isLoading = clamped < 100,
                hasFinishedInitialLoad = finishedInitial,
            )
        }
    }

    fun onPageFinished(url: String?, canGoBack: Boolean, canGoForward: Boolean) {
        val safeUrl = url?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: _uiState.value.currentUrl
        _uiState.update { current ->
            current.copy(
                currentUrl = safeUrl,
                displayHost = AppConfig.displayHost(safeUrl),
                isLoading = false,
                loadProgress = 100,
                hasFinishedInitialLoad = true,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
        }
    }

    fun onTitleReceived(rawTitle: String?) {
        val cleaned = rawTitle?.trim()?.takeIf { isMeaningfulTitle(it) } ?: return
        prefs.edit().putString(AppConfig.KEY_LAST_TITLE, cleaned).apply()
        _uiState.update { it.copy(pageTitle = cleaned) }
    }

    fun onNavigationStateChanged(canGoBack: Boolean, canGoForward: Boolean) {
        _uiState.update {
            it.copy(canGoBack = canGoBack, canGoForward = canGoForward)
        }
    }

    fun onMainFrameError() {
        val online = networkMonitor.refreshNow()
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                isOnline = online,
                hasFinishedInitialLoad = true,
                errorState = if (online) WebErrorState.LoadFailed else WebErrorState.Offline,
            )
        }
    }

    fun onSslError() {
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                hasFinishedInitialLoad = true,
                errorState = WebErrorState.SslBlocked,
            )
        }
    }

    fun onRetryRequested(): Boolean {
        val online = networkMonitor.refreshNow()
        if (!online) {
            _uiState.update {
                it.copy(
                    isOnline = false,
                    isLoading = false,
                    errorState = WebErrorState.Offline,
                )
            }
            return false
        }
        _uiState.update {
            it.copy(
                isOnline = true,
                isLoading = true,
                loadProgress = 10,
                errorState = null,
            )
        }
        return true
    }

    fun setFullscreen(enabled: Boolean) {
        _uiState.update { it.copy(isFullscreen = enabled) }
    }

    fun showJsDialog(dialog: JsDialogState) {
        dismissCurrentDialogSafely()
        _uiState.update { it.copy(jsDialog = dialog) }
    }

    fun resolveAlertDialog() {
        val dialog = _uiState.value.jsDialog as? JsDialogState.Alert
        dialog?.result?.confirm()
        _uiState.update { it.copy(jsDialog = null) }
    }

    fun resolveConfirmDialog(confirmed: Boolean) {
        val dialog = _uiState.value.jsDialog as? JsDialogState.Confirm
        if (confirmed) dialog?.result?.confirm() else dialog?.result?.cancel()
        _uiState.update { it.copy(jsDialog = null) }
    }

    fun resolvePromptDialog(value: String?) {
        val dialog = _uiState.value.jsDialog as? JsDialogState.Prompt
        if (value != null) dialog?.result?.confirm(value) else dialog?.result?.cancel()
        _uiState.update { it.copy(jsDialog = null) }
    }

    private fun dismissCurrentDialogSafely() {
        when (val existing = _uiState.value.jsDialog) {
            is JsDialogState.Alert -> existing.result.cancel()
            is JsDialogState.Confirm -> existing.result.cancel()
            is JsDialogState.Prompt -> existing.result.cancel()
            null -> Unit
        }
    }

    private fun isMeaningfulTitle(title: String): Boolean {
        if (title.isBlank()) return false
        val lower = title.lowercase()
        return !lower.startsWith("http://") &&
            !lower.startsWith("https://") &&
            lower != "about:blank" &&
            !lower.contains("googleusercontent.com") &&
            !lower.contains("script.google.com") &&
            lower != "webpage not available"
    }

    override fun onCleared() {
        dismissCurrentDialogSafely()
        networkMonitor.unregister()
        super.onCleared()
    }
}
