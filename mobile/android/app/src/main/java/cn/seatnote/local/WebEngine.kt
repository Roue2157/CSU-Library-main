package cn.seatnote.local

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewStartUpConfig
import java.util.concurrent.Executor

/** Process-local, lazy WebView startup. Preparation alone never navigates to the library. */
object WebEngine {
    fun configure(view: WebView) {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setSupportMultipleWindows(false)
            useWideViewPort = true
            loadWithOverviewMode = true
        }
    }

    fun mobileSize(view: WebView) {
        val width = view.context.dp(390)
        val height = view.context.dp(844)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0,0,width,height)
    }

    private val main = Handler(Looper.getMainLooper())
    private val waiters = mutableListOf<(Boolean)->Unit>()
    private var started = false
    private var ready = false

    @OptIn(WebViewCompat.ExperimentalAsyncStartUp::class)
    fun start(context:Context, then: ((Boolean)->Unit)? = null) {
        if (ready) {
            then?.invoke(true)
            return
        }
        if (then != null) waiters.add(then)
        if (started) return
        started = true
        val background = Executor { task ->
            Thread({
                try {
                    task.run()
                } catch (_: Exception) {
                    main.post { finish(false) }
                }
            }, "Seat-WebView").start()
        }
        try {
            WebViewCompat.startUpWebView(context.applicationContext,
                WebViewStartUpConfig.Builder(background).build()) {
                main.post { finish(true) }
            }
        } catch (_: Exception) {
            finish(false)
        }
    }

    private fun finish(success:Boolean) {
        ready = success
        started = success
        val callbacks = waiters.toList()
        waiters.clear()
        for (callback in callbacks) callback(success)
    }
}
