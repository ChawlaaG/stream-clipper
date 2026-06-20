package com.streamclipper.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Custom WebView pre-configured for live stream playback.
 *
 * Key settings:
 * - JavaScript enabled (required for all stream platforms)
 * - Media autoplay without user gesture (streams start automatically)
 * - DOM storage enabled (for platform player state)
 * - Mixed content allowed (some embeds load http sub-resources)
 */
@SuppressLint("SetJavaScriptEnabled")
class StreamWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    init {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportMultipleWindows(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
        }
        webViewClient = WebViewClient()
        webChromeClient = WebChromeClient()
        setBackgroundColor(0xFF1A1A2E.toInt())
    }

    fun loadStreamUrl(url: String) {
        loadUrl(url)
    }
}
