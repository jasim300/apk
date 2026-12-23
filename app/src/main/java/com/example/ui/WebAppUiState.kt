package com.example.ui

import android.webkit.JsPromptResult
import android.webkit.JsResult

sealed interface WebErrorState {
    data object Offline : WebErrorState
    data object LoadFailed : WebErrorState
    data object SslBlocked : WebErrorState
}

sealed interface JsDialogState {
    data class Alert(
        val message: String,
        val result: JsResult,
    ) : JsDialogState

    data class Confirm(
        val message: String,
        val result: JsResult,
    ) : JsDialogState

    data class Prompt(
        val message: String,
        val defaultValue: String,
        val result: JsPromptResult,
    ) : JsDialogState
}

data class WebAppUiState(
    val currentUrl: String,
    val displayHost: String,
    val pageTitle: String? = null,
    val isLoading: Boolean = true,
    val loadProgress: Int = 0,
    val hasFinishedInitialLoad: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isFullscreen: Boolean = false,
    val isOnline: Boolean = true,
    val errorState: WebErrorState? = null,
    val jsDialog: JsDialogState? = null,
)
