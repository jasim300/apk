package com.example.ui

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Environment
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.AppConfig

class WebViewController(
    private val webView: WebView,
) {
    fun canGoBack(): Boolean = webView.canGoBack()
    fun canGoForward(): Boolean = webView.canGoForward()

    fun goBack(): Boolean {
        return if (webView.canGoBack()) {
            webView.goBack()
            true
        } else {
            false
        }
    }

    fun goForward() {
        if (webView.canGoForward()) {
            webView.goForward()
        }
    }

    fun reload() {
        val current = webView.url
        if (current.isNullOrBlank() || current == "about:blank") {
            webView.loadUrl(AppConfig.HOME_URL)
        } else {
            webView.reload()
        }
    }

    fun loadHome() {
        webView.loadUrl(AppConfig.HOME_URL)
    }

    fun clearCacheAndReload() {
        webView.clearCache(true)
        CookieManager.getInstance().flush()
        webView.loadUrl(AppConfig.HOME_URL)
    }
}

data class WebViewCallbacks(
    val onPageStarted: (String?) -> Unit,
    val onPageFinished: (url: String?, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    val onProgressChanged: (Int) -> Unit,
    val onTitleReceived: (String?) -> Unit,
    val onNavigationStateChanged: (canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    val onMainFrameError: () -> Unit,
    val onSslError: () -> Unit,
    val onOpenExternalUrl: (Uri) -> Unit,
    val onShowFileChooser: (
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams?,
    ) -> Boolean,
    val onJsDialog: (JsDialogState) -> Unit,
    val onDownloadMessage: (started: Boolean) -> Unit,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun rememberManagedWebView(
    callbacks: WebViewCallbacks,
    initialOnline: Boolean,
): Pair<WebView, WebViewController> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val webView = remember {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(true)
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                textZoom = 100
                // Security hardening: disable local file/content URI reads & mixed HTTP content
                allowFileAccess = false
                allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                mediaPlaybackRequiresUserGesture = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    safeBrowsingEnabled = true
                }
            }

            // Required for Google Apps Script sandboxed googleusercontent.com iframes
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            isVerticalScrollBarEnabled = true
            overScrollMode = WebView.OVER_SCROLL_IF_CONTENT_SCROLLS

            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                handleDownload(
                    context = context,
                    url = url,
                    userAgent = userAgent,
                    contentDisposition = contentDisposition,
                    mimeType = mimeType,
                    callbacks = callbacks,
                )
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    return routeUri(
                        uri = request.url,
                        onOpenExternal = callbacks.onOpenExternalUrl,
                    )
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    callbacks.onPageStarted(url)
                    callbacks.onNavigationStateChanged(view.canGoBack(), view.canGoForward())
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    CookieManager.getInstance().flush()
                    callbacks.onPageFinished(url, view.canGoBack(), view.canGoForward())
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError,
                ) {
                    super.onReceivedError(view, request, error)
                    if (!request.isForMainFrame) return
                    // Ignore transient redirect cancellations from Google Apps Script 302 hops
                    val code = error.errorCode
                    if (code == ERROR_UNKNOWN || code == ERROR_UNSUPPORTED_SCHEME) return
                    if (error.description?.toString()?.contains("ERR_ABORTED", ignoreCase = true) == true) {
                        return
                    }
                    callbacks.onMainFrameError()
                }

                override fun onReceivedSslError(
                    view: WebView,
                    handler: SslErrorHandler,
                    error: SslError,
                ) {
                    // Never proceed past SSL errors
                    handler.cancel()
                    callbacks.onSslError()
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    super.onProgressChanged(view, newProgress)
                    callbacks.onProgressChanged(newProgress)
                }

                override fun onReceivedTitle(view: WebView, title: String?) {
                    super.onReceivedTitle(view, title)
                    callbacks.onTitleReceived(title)
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    return callbacks.onShowFileChooser(filePathCallback, fileChooserParams)
                }

                override fun onCreateWindow(
                    view: WebView,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?,
                ): Boolean {
                    if (resultMsg == null) return false
                    val tempWebView = WebView(view.context).apply {
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                tempView: WebView,
                                request: WebResourceRequest,
                            ): Boolean {
                                val target = request.url
                                if (AppConfig.isTrustedInAppHost(target)) {
                                    view.loadUrl(target.toString())
                                } else if (AppConfig.isSafeBrowserUrl(target) ||
                                    AppConfig.isExternalActionScheme(target)
                                ) {
                                    callbacks.onOpenExternalUrl(target)
                                }
                                tempView.destroy()
                                return true
                            }
                        }
                    }
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = tempWebView
                    resultMsg.sendToTarget()
                    return true
                }

                override fun onJsAlert(
                    view: WebView,
                    url: String?,
                    message: String?,
                    result: JsResult,
                ): Boolean {
                    callbacks.onJsDialog(
                        JsDialogState.Alert(message = message.orEmpty(), result = result)
                    )
                    return true
                }

                override fun onJsConfirm(
                    view: WebView,
                    url: String?,
                    message: String?,
                    result: JsResult,
                ): Boolean {
                    callbacks.onJsDialog(
                        JsDialogState.Confirm(message = message.orEmpty(), result = result)
                    )
                    return true
                }

                override fun onJsPrompt(
                    view: WebView,
                    url: String?,
                    message: String?,
                    defaultValue: String?,
                    result: JsPromptResult,
                ): Boolean {
                    callbacks.onJsDialog(
                        JsDialogState.Prompt(
                            message = message.orEmpty(),
                            defaultValue = defaultValue.orEmpty(),
                            result = result,
                        )
                    )
                    return true
                }
            }

            if (initialOnline) {
                loadUrl(AppConfig.HOME_URL)
            }
        }
    }

    val controller = remember(webView) { WebViewController(webView) }

    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    webView.onPause()
                    CookieManager.getInstance().flush()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            webView.stopLoading()
            webView.destroy()
        }
    }

    return webView to controller
}

@Composable
fun ManagedWebViewHost(
    webView: WebView,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView
        },
        modifier = modifier,
    )
}

private fun routeUri(
    uri: Uri?,
    onOpenExternal: (Uri) -> Unit,
): Boolean {
    if (uri == null) return true
    if (AppConfig.isTrustedInAppHost(uri)) {
        return false
    }
    if (AppConfig.isExternalActionScheme(uri) || AppConfig.isSafeBrowserUrl(uri)) {
        onOpenExternal(uri)
        return true
    }
    // Block javascript:, file:, content:, data:, intent:, and unknown schemes
    return true
}

private fun handleDownload(
    context: Context,
    url: String,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?,
    callbacks: WebViewCallbacks,
) {
    val parsed = Uri.parse(url)
    if (!AppConfig.isHttpsUrl(parsed)) {
        callbacks.onDownloadMessage(false)
        return
    }
    try {
        val fileName = AppConfig.sanitizeDownloadFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(parsed).apply {
            if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
            if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
            setTitle(fileName)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.enqueue(request)
        callbacks.onDownloadMessage(true)
    } catch (_: Exception) {
        callbacks.onOpenExternalUrl(parsed)
    }
}
