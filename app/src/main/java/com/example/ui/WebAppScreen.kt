package com.example.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppConfig
import com.example.ui.components.BrandedSplashOverlay
import com.example.ui.components.ExitFullscreenPill
import com.example.ui.components.JsDialogHost
import com.example.ui.components.OfflineErrorOverlay
import com.example.ui.components.WebAppTopBar
import kotlinx.coroutines.launch

@Composable
fun WebAppScreen(
    viewModel: WebAppViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val msgLinkCopied = stringResource(R.string.msg_link_copied)
    val msgCacheCleared = stringResource(R.string.msg_cache_cleared)
    val msgDownloadStarted = stringResource(R.string.msg_download_started)
    val msgDownloadFailed = stringResource(R.string.msg_download_failed)
    val msgNoAppFound = stringResource(R.string.msg_no_app_found)
    val msgBackHome = stringResource(R.string.msg_back_home)
    val msgUploadCancelled = stringResource(R.string.msg_upload_cancelled)
    val msgReconnected = stringResource(R.string.msg_reconnected)
    val shareChooserTitle = stringResource(R.string.share_chooser_title)
    val fileChooserTitle = stringResource(R.string.file_chooser_title)

    fun showMessage(text: String) {
        scope.launch {
            snackbarHostState.showSnackbar(message = text, duration = SnackbarDuration.Short)
        }
    }

    fun openExternal(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            showMessage(msgNoAppFound)
        }
    }

    // Zero-permission file upload bridge for <input type="file"> inside Google Apps Script
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = pendingFileCallback
        pendingFileCallback = null
        if (callback == null) return@rememberLauncherForActivityResult

        val uris = if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clip = data?.clipData
            when {
                clip != null && clip.itemCount > 0 -> {
                    Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
                }
                data?.data != null -> arrayOf(data.data!!)
                else -> WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
            }
        } else {
            showMessage(msgUploadCancelled)
            null
        }
        callback.onReceiveValue(uris)
    }

    val callbacks = remember(viewModel) {
        WebViewCallbacks(
            onPageStarted = viewModel::onPageStarted,
            onPageFinished = viewModel::onPageFinished,
            onProgressChanged = viewModel::onProgressChanged,
            onTitleReceived = viewModel::onTitleReceived,
            onNavigationStateChanged = viewModel::onNavigationStateChanged,
            onMainFrameError = viewModel::onMainFrameError,
            onSslError = viewModel::onSslError,
            onOpenExternalUrl = ::openExternal,
            onShowFileChooser = { callback, params ->
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = callback
                val baseIntent = params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                val chooser = Intent.createChooser(baseIntent, fileChooserTitle)
                try {
                    fileChooserLauncher.launch(chooser)
                    true
                } catch (_: ActivityNotFoundException) {
                    pendingFileCallback = null
                    callback.onReceiveValue(null)
                    showMessage(msgNoAppFound)
                    false
                }
            },
            onJsDialog = viewModel::showJsDialog,
            onDownloadMessage = { started ->
                showMessage(if (started) msgDownloadStarted else msgDownloadFailed)
            },
        )
    }

    val (webView, controller) = rememberManagedWebView(
        callbacks = callbacks,
        initialOnline = uiState.isOnline,
    )

    LaunchedEffect(viewModel, controller) {
        viewModel.events.collect { event ->
            when (event) {
                WebAppEvent.AutoReconnectReload -> {
                    showMessage(msgReconnected)
                    controller.reload()
                }
            }
        }
    }

    // Intercept system back button to navigate inside WebView or exit fullscreen first
    BackHandler(enabled = uiState.isFullscreen || uiState.canGoBack) {
        when {
            uiState.isFullscreen -> viewModel.setFullscreen(false)
            controller.goBack() -> Unit
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding(),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (uiState.isFullscreen) Modifier.statusBarsPadding() else Modifier)
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                if (!uiState.isFullscreen) {
                    WebAppTopBar(
                        uiState = uiState,
                        onBackClick = { controller.goBack() },
                        onForwardClick = { controller.goForward() },
                        onRefreshClick = {
                            if (viewModel.onRetryRequested()) {
                                controller.reload()
                            }
                        },
                        onHomeClick = {
                            if (viewModel.onRetryRequested()) {
                                controller.loadHome()
                                showMessage(msgBackHome)
                            }
                        },
                        onShareClick = {
                            shareUrl(context, AppConfig.HOME_URL, shareChooserTitle)
                        },
                        onCopyLinkClick = {
                            copyUrl(context, AppConfig.HOME_URL)
                            showMessage(msgLinkCopied)
                        },
                        onOpenInBrowserClick = {
                            openExternal(Uri.parse(AppConfig.HOME_URL))
                        },
                        onToggleFullscreen = {
                            viewModel.setFullscreen(true)
                        },
                        onClearCacheClick = {
                            if (viewModel.onRetryRequested()) {
                                controller.clearCacheAndReload()
                                showMessage(msgCacheCleared)
                            }
                        },
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    ManagedWebViewHost(
                        webView = webView,
                        modifier = Modifier.fillMaxSize(),
                    )

                    val errorState = uiState.errorState
                    androidx.compose.animation.AnimatedVisibility(
                        visible = errorState != null,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        if (errorState != null) {
                            OfflineErrorOverlay(
                                errorState = errorState,
                                onRetry = {
                                    if (viewModel.onRetryRequested()) {
                                        controller.reload()
                                    }
                                },
                                onOpenInBrowser = {
                                    openExternal(Uri.parse(AppConfig.HOME_URL))
                                },
                            )
                        }
                    }
                }
            }

            ExitFullscreenPill(
                visible = uiState.isFullscreen,
                onExitFullscreen = { viewModel.setFullscreen(false) },
                modifier = Modifier.align(Alignment.TopEnd),
            )

            BrandedSplashOverlay(
                visible = !uiState.hasFinishedInitialLoad && uiState.errorState == null,
                title = uiState.pageTitle,
                progress = uiState.loadProgress,
            )

            JsDialogHost(
                dialogState = uiState.jsDialog,
                onAlertConfirm = viewModel::resolveAlertDialog,
                onConfirmResult = viewModel::resolveConfirmDialog,
                onPromptResult = viewModel::resolvePromptDialog,
            )
        }
    }
}

private fun shareUrl(context: Context, url: String, chooserTitle: String) {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, url)
    }
    try {
        context.startActivity(Intent.createChooser(shareIntent, chooserTitle))
    } catch (_: ActivityNotFoundException) {
        // Ignore safely if no share target exists
    }
}

private fun copyUrl(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Web App URL", url))
}
