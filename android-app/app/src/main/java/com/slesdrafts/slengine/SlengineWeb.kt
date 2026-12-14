package com.slesdrafts.slengine

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** Shared WebView setup for the full app and the floating window. */
object SlengineWeb {
    const val HOME_URL = "https://slesdrafts.com/"
    private const val HOST = "slesdrafts.com"

    val SURFACE: Int = Color.parseColor("#0A0A0A")
    val GREEN: Int = Color.parseColor("#3ECF8E")

    /**
     * In the floating window there is no activity, so Android can't open the native dropdown popup of
     * an HTML `<select>` (it would crash). This turns every select into a small inline list instead.
     */
    private const val INLINE_SELECTS_JS = """
        (function () {
          if (window.__slInlineSelects) return; window.__slInlineSelects = true;
          function fix(root) {
            (root.querySelectorAll ? root.querySelectorAll('select') : []).forEach(function (s) {
              if (!s.multiple && (!s.size || s.size < 2)) s.size = Math.max(2, Math.min(5, s.options.length));
            });
          }
          fix(document);
          new MutationObserver(function (ms) {
            ms.forEach(function (m) { m.addedNodes.forEach(function (n) { if (n.nodeType === 1) { fix(n); if (n.tagName === 'SELECT') fix(n.parentNode); } }); });
          }).observe(document.documentElement, { childList: true, subtree: true });
        })();
    """

    /**
     * @param inOverlay true for the floating window (no activity): dialogs are skipped and
     *                  `<select>` fields become inline lists.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, inOverlay: Boolean = false): WebView = WebView(context).apply {
        setBackgroundColor(SURFACE)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "$userAgentString SlengineAndroid/1"
        }
        // In the full app, alert()/confirm()/prompt() show as normal dialogs.
        if (!inOverlay) webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                if (inOverlay) view.evaluateJavascript(INLINE_SELECTS_JS, null)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                val host = uri.host ?: return false
                // Keep slesdrafts.com inside the app, open everything else in the browser.
                if (host == HOST || host.endsWith(".$HOST")) return false
                return try {
                    view.context.startActivity(
                        Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                } catch (e: ActivityNotFoundException) {
                    false
                }
            }
        }
    }
}
