package com.example.data

import android.net.Uri
import android.webkit.URLUtil

object AppConfig {
    /**
     * Canonical Google Apps Script web app URL (cleaned of tracking query parameters).
     */
    const val HOME_URL: String =
        "https://script.google.com/macros/s/AKfycbzxY9DkiageYzPVy7GmfQXo7DqoMzgUeH15t2ALONBGy_soeiUr9rGPK1gCrQxxZICG3A/exec"

    const val HOME_HOST: String = "script.google.com"
    const val PREFS_NAME: String = "webapp_portal_prefs"
    const val KEY_LAST_TITLE: String = "last_page_title"

    private val TRUSTED_WEBVIEW_HOSTS = setOf(
        "script.google.com",
        "script.googleusercontent.com",
        "docs.google.com",
        "drive.google.com",
        "forms.gle",
        "accounts.google.com",
        "ssl.gstatic.com",
        "www.gstatic.com",
    )

    private val TRUSTED_HOST_SUFFIXES = listOf(
        ".googleusercontent.com",
        ".google.com",
        ".gstatic.com",
    )

    private val EXTERNAL_ACTION_SCHEMES = setOf(
        "tel",
        "mailto",
        "sms",
    )

    fun isHttpsUrl(uri: Uri?): Boolean =
        uri != null && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()

    fun isTrustedInAppHost(uri: Uri?): Boolean {
        if (!isHttpsUrl(uri)) return false
        val host = uri?.host?.lowercase() ?: return false
        if (host in TRUSTED_WEBVIEW_HOSTS) return true
        return TRUSTED_HOST_SUFFIXES.any { host.endsWith(it) }
    }

    fun isExternalActionScheme(uri: Uri?): Boolean {
        val scheme = uri?.scheme?.lowercase() ?: return false
        return scheme in EXTERNAL_ACTION_SCHEMES
    }

    fun isSafeBrowserUrl(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
    }

    fun displayHost(url: String?): String {
        val uri = url?.let { Uri.parse(it) }
        val host = uri?.host?.lowercase() ?: return HOME_HOST
        return if (host.endsWith("googleusercontent.com") || host == HOME_HOST) {
            HOME_HOST
        } else {
            host
        }
    }

    fun sanitizeDownloadFileName(
        url: String,
        contentDisposition: String?,
        mimeType: String?,
    ): String {
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val cleaned = guessed
            .replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")
            .trim()
            .trimStart('.')
        return cleaned.ifBlank { "download_${System.currentTimeMillis()}" }
    }
}
