package by.langvest.bred.bridge

import android.app.Activity
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import by.langvest.bred.R
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject
import org.json.JSONTokener

class LoginBottomSheet(
    private val activity: Activity,
    private val config: LoginConfig,
    private val onFinished: (BridgeOutcome) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var dialog: BottomSheetDialog? = null
    private var authWebView: WebView? = null
    private var finished = false
    private var pollRunnable: Runnable? = null

    fun show() {
        if (finished) return

        val sheetDialog = BottomSheetDialog(activity)
        val content = LayoutInflater.from(activity).inflate(R.layout.sheet_login, null)
        content.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            activity.resources.displayMetrics.heightPixels
        )
        val webView = content.findViewById<WebView>(R.id.authWebView)
        val progress = content.findViewById<ProgressBar>(R.id.loginProgress)
        val closeButton = content.findViewById<ImageButton>(R.id.closeButton)

        dialog = sheetDialog
        authWebView = webView

        closeButton.setOnClickListener { sheetDialog.dismiss() }
        configureWebView(webView, progress)

        sheetDialog.window?.let { dialogWindow ->
            WindowCompat.setDecorFitsSystemWindows(dialogWindow, false)
        }

        ViewCompat.setOnApplyWindowInsetsListener(content) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }

        sheetDialog.setContentView(content)
        sheetDialog.setCanceledOnTouchOutside(false)
        val behavior = sheetDialog.behavior
        behavior.isFitToContents = false
        behavior.halfExpandedRatio = 0.8f
        behavior.skipCollapsed = true
        sheetDialog.setOnDismissListener {
            if (!finished) {
                finish(
                    BridgeOutcome.Failure("LoginCancelledError", "Login window was closed."),
                    dismissDialog = false
                )
            }
        }
        sheetDialog.setOnShowListener {
            sheetDialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            behavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
        }

        try {
            sheetDialog.show()
        } catch (e: Exception) {
            dialog = null
            authWebView = null
            finished = true
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
            onFinished(BridgeOutcome.Failure("LoginWindowError", "Could not open login window."))
            return
        }

        try {
            webView.loadUrl(config.loginUrl)
        } catch (e: Exception) {
            finish(BridgeOutcome.Failure("LoginWindowError", "Could not load login page."))
            return
        }

        handler.postDelayed(
            {
                finish(BridgeOutcome.Failure("LoginTimeoutError", "Login timeout."))
            },
            config.timeoutMs
        )
        startPolling()
    }

    fun cancel() {
        finish(BridgeOutcome.Failure("LoginCancelledError", "Login cancelled."))
    }

    private fun configureWebView(webView: WebView, progress: ProgressBar) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            loadsImagesAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress.visibility = View.GONE
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString() ?: return true
                return !BridgeOrigins.isAllowedAuthNavigation(url)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
            }
        }
    }

    private fun startPolling() {
        if (finished || pollRunnable != null) return
        val runnable = object : Runnable {
            override fun run() {
                if (finished) return
                val webView = authWebView ?: return
                readStorageValue(webView) { raw ->
                    if (finished) return@readStorageValue
                    if (raw != null && BridgeRules.isFreshStorageValue(raw, config.freshness)) {
                        finish(BridgeOutcome.Success(JSONObject().put("storageValue", raw)))
                    } else {
                        handler.postDelayed(this, POLL_INTERVAL_MS)
                    }
                }
            }
        }
        pollRunnable = runnable
        handler.postDelayed(runnable, POLL_INTERVAL_MS)
    }

    private fun readStorageValue(webView: WebView, onValue: (String?) -> Unit) {
        val originLiteral = JSONObject.quote(config.authOrigin)
        val storageKeyLiteral = JSONObject.quote(config.storageKey)
        val script = """
            (function () {
                try {
                    if (window.location.origin !== $originLiteral) return null;
                    return window.localStorage.getItem($storageKeyLiteral);
                } catch (e) {
                    return null;
                }
            })()
        """.trimIndent()

        try {
            webView.evaluateJavascript(script) { result ->
                val value = try {
                    if (result.isNullOrBlank() || result == "null") {
                        null
                    } else {
                        JSONTokener(result).nextValue() as? String
                    }
                } catch (_: Exception) {
                    null
                }
                onValue(value)
            }
        } catch (_: Exception) {
            onValue(null)
        }
    }

    private fun finish(outcome: BridgeOutcome, dismissDialog: Boolean = true) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)

        val sheetDialog = dialog
        dialog = null
        val webView = authWebView
        authWebView = null

        if (dismissDialog) {
            try {
                sheetDialog?.dismiss()
            } catch (_: Exception) {
            }
        }

        try {
            webView?.stopLoading()
        } catch (_: Exception) {
        }
        try {
            val originsToClear = BridgeOrigins.AUTH_NAVIGATION_ORIGINS + config.authOrigin
            originsToClear.forEach { origin ->
                WebStorage.getInstance().deleteOrigin(origin)
            }
        } catch (_: Exception) {
        }
        try {
            CookieManager.getInstance().removeAllCookies(null)
        } catch (_: Exception) {
        }
        try {
            (webView?.parent as? ViewGroup)?.removeView(webView)
            webView?.destroy()
        } catch (_: Exception) {
        }

        onFinished(outcome)
    }

    companion object {
        private const val POLL_INTERVAL_MS = 300L
    }
}
