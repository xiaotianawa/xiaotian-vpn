package com.xiaotian.vpn.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xiaotian.vpn.R
import com.xiaotian.vpn.databinding.ActivityWebBinding

/**
 * 内置浏览器：顶栏 + 细进度条 + WebView。
 *
 * 做法参考 GitHub 上常见的 in-app WebView 实现（Android 官方 WebView 示例、
 * v2er-app/Android 的全屏 WebView 页面）：
 *  - http/https 链接一律留在 WebView 里；其它协议（tel:、mailto: 等）交给系统；
 *  - 进度条只由 WebChromeClient.onProgressChanged 控制，不在 onPageFinished 里重复处理；
 *  - 系统返回键：能后退就后退网页，否则关闭页面；
 *  - onDestroy 里把 WebView 从父布局摘下并 destroy，避免泄漏。
 */
class WebActivity : AppCompatActivity() {

    private lateinit var b: ActivityWebBinding
    private var url = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 和主界面一样的沉浸式：内容延伸到系统栏下面，再用 insets 手动留出空间
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT

        b = ActivityWebBinding.inflate(layoutInflater)
        setContentView(b.root)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(window, b.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        url = intent.getStringExtra(EXTRA_URL).orEmpty()
        b.title.text = intent.getStringExtra(EXTRA_TITLE).orEmpty()

        b.btnClose.setOnClickListener { finish() }
        b.errorView.setOnClickListener {
            b.errorView.visibility = View.GONE
            b.webView.reload()
        }

        b.webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        b.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                if (scheme == "http" || scheme == "https") return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                    // 没有能处理的应用，忽略
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                b.errorView.visibility = View.GONE
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) b.errorView.visibility = View.VISIBLE
            }
        }
        b.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                b.progress.progress = newProgress
                b.progress.visibility = if (newProgress in 0..99) View.VISIBLE else View.GONE
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (b.webView.canGoBack()) b.webView.goBack() else finish()
            }
        })

        if (savedInstanceState != null) {
            b.webView.restoreState(savedInstanceState)
        } else if (url.isNotEmpty()) {
            b.webView.loadUrl(url)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        b.webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        b.webView.onResume()
    }

    override fun onPause() {
        b.webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        (b.webView.parent as? ViewGroup)?.removeView(b.webView)
        b.webView.stopLoading()
        b.webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"

        fun start(context: Context, url: String, title: String) {
            context.startActivity(
                Intent(context, WebActivity::class.java)
                    .putExtra(EXTRA_URL, url)
                    .putExtra(EXTRA_TITLE, title)
            )
        }
    }
}
