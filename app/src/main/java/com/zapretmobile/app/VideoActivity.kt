package com.zapretmobile.app

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.zapretmobile.app.vpn.LoopbackProxy
import com.zapretmobile.app.vpn.ServiceMode
import com.zapretmobile.app.vpn.VpnStateHolder
import com.zapretmobile.app.vpn.VpnStatus
import kotlinx.coroutines.launch

/** Only this app's WebView uses the override. No device network settings are changed. */
class VideoActivity : ComponentActivity() {
    private var browser: WebView? = null
    private var overlay: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var controller: ProxyController? = null

    private fun available() = ServiceMode.proxy(this) &&
        VpnStateHolder.state.value.status == VpnStatus.RUNNING

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!available()) return finish()
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val area = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(area.left, area.top, area.right, area.bottom)
            insets
        }
        try {
            check(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
            val config = ProxyConfig.Builder()
                .addProxyRule("http://${LoopbackProxy.HOST}:${LoopbackProxy.PORT}").build()
            controller = ProxyController.getInstance()
            controller!!.setProxyOverride(config, mainExecutor) {
                if (!isFinishing && !isDestroyed && available()) {
                    runCatching { showBrowser(root) }.onFailure { unavailable() }
                }
            }
        } catch (_: RuntimeException) {
            unavailable()
        }
        lifecycleScope.launch {
            VpnStateHolder.state.collect { if (!available()) finish() }
        }
    }

    private fun unavailable() {
        Toast.makeText(this, "Встроенный просмотр недоступен. Обновите Android System WebView.", Toast.LENGTH_LONG).show()
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showBrowser(root: FrameLayout) {
        val web = WebView(this)
        browser = web
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        val chrome = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, value: Int) {
                progress.progress = value
                progress.visibility = if (value >= 100) View.INVISIBLE else View.VISIBLE
            }
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (overlay != null) return callback.onCustomViewHidden()
                overlay = view
                fullscreenCallback = callback
                layout.visibility = View.GONE
                root.addView(view, FrameLayout.LayoutParams(-1, -1))
                WindowInsetsControllerCompat(window, root).hide(WindowInsetsCompat.Type.systemBars())
            }
            override fun onHideCustomView() {
                overlay?.let { root.removeView(it) }
                overlay = null
                layout.visibility = View.VISIBLE
                WindowInsetsControllerCompat(window, root).show(WindowInsetsCompat.Type.systemBars())
                val callback = fullscreenCallback
                fullscreenCallback = null
                callback?.onCustomViewHidden()
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    overlay != null -> chrome.onHideCustomView()
                    web.canGoBack() -> web.goBack()
                    else -> finish()
                }
            }
        })
        bar.addView(Button(this).apply { text = "Закрыть"; setOnClickListener { finish() } })
        bar.addView(TextView(this).apply {
            text = "YouTube • веб"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(Button(this).apply { text = "Обновить"; setOnClickListener { web.reload() } })
        layout.addView(bar, -1, -2)
        layout.addView(progress, -1, 5)
        layout.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(layout, -1, -1)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        web.webChromeClient = chrome
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val url = request.url
                val host = url.host?.lowercase() ?: return true
                return url.scheme != "https" || !(host == "youtube.com" || host.endsWith(".youtube.com") ||
                    host == "consent.google.com" || host == "youtu.be")
            }
        }
        web.loadUrl("https://m.youtube.com/")
    }

    override fun onPause() {
        browser?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        browser?.onResume()
    }

    override fun onDestroy() {
        browser?.let {
            if (overlay != null) it.webChromeClient?.onHideCustomView()
            it.stopLoading()
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        browser = null
        runCatching { controller?.clearProxyOverride(mainExecutor) {} }
        super.onDestroy()
    }
}
