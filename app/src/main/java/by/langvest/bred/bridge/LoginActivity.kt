package by.langvest.bred.bridge

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ProgressBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewCompat
import by.langvest.bred.R
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference

class LoginActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private lateinit var progress: ProgressBar
    private lateinit var config: LoginConfig
    private var requestToken: String = ""
    private val handler = Handler(Looper.getMainLooper())
    private var finished = false

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (finished) return
            checkAuth()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestToken = intent.getStringExtra(EXTRA_REQUEST_TOKEN).orEmpty()
        val parsedConfig = parseConfig(intent)
        if (parsedConfig == null) {
            finishWithFailure("LoginConfigError", "Invalid login configuration.")
            return
        }
        config = parsedConfig

        current = WeakReference(this)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        setContentView(R.layout.activity_login)

        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }

        webView = findViewById(R.id.authWebView)
        progress = findViewById(R.id.loginProgress)
        configureWebView(webView)

        handler.postDelayed(
            { finishWithFailure("LoginTimeoutError", "Login timeout.") },
            config.timeoutMs
        )
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)

        try {
            webView.loadUrl(config.loginUrl)
        } catch (_: Exception) {
            finishWithFailure("LoginWindowError", "Could not load login page.")
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (current?.get() === this) current = null
        if (::webView.isInitialized) {
            try {
                webView.stopLoading()
            } catch (_: Exception) {
            }
            if (::config.isInitialized) {
                try {
                    (BridgeOrigins.AUTH_NAVIGATION_ORIGINS + config.authOrigin).forEach { origin ->
                        WebStorage.getInstance().deleteOrigin(origin)
                    }
                } catch (_: Exception) {
                }
                try {
                    CookieManager.getInstance().removeAllCookies(null)
                } catch (_: Exception) {
                }
            }
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }

    private fun configureWebView(webView: WebView) {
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
        webView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES

        try {
            WebViewCompat.addDocumentStartJavaScript(
                webView,
                buildAuthCaptureScript(config.storageKey),
                BridgeOrigins.AUTH_NAVIGATION_ORIGINS
            )
        } catch (_: Exception) {
        }

        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progress.visibility = View.GONE
                checkAuth()
                enhanceLoginPage()
                resetInitialAutofillFocus()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString() ?: return true
                // Корень oauth-домена отдаёт 403 nginx; не даём случайно уйти туда по ссылке в шапке.
                if (url == "https://oauth.rios.unibel.by" || url == "https://oauth.rios.unibel.by/") return true
                return !BridgeOrigins.isAllowedAuthNavigation(url)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
            }
        }
    }

    private fun checkAuth() {
        if (finished) return
        val originLiteral = JSONObject.quote(config.authOrigin)
        val keyLiteral = JSONObject.quote(config.storageKey)
        val script = """
            (function () {
                try {
                    if (window.location.origin !== $originLiteral) return null;
                    var direct = window.localStorage.getItem($keyLiteral);
                    var captured = null;
                    try { captured = window.sessionStorage.getItem('__bred_auth_capture'); } catch (e) {}
                    return direct || captured;
                } catch (e) {
                    return null;
                }
            })()
        """.trimIndent()

        try {
            webView.evaluateJavascript(script) { result ->
                if (finished) return@evaluateJavascript
                val value = parseJavascriptString(result)
                if (value != null && BridgeRules.isFreshStorageValue(value, config.freshness)) {
                    finishWithSuccess(value)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun enhanceLoginPage() {
        try {
            webView.evaluateJavascript(LOGIN_AUTOFILL_SCRIPT, null)
        } catch (_: Exception) {
        }
    }

    /**
     * Официальная страница входа ставит autofocus на логин до касания пользователя.
     * Из-за этого WebView открывает раннюю Autofill-сессию, которую Яндекс не отдаёт
     * на первом тапе. Снимаем скрытый начальный фокус и закрываем раннюю сессию,
     * чтобы первый же тап по полю открывал свежую подсказку автозаполнения.
     */
    private fun resetInitialAutofillFocus() {
        val autofillManager = getSystemService(AutofillManager::class.java)
        handler.postDelayed({
            if (finished || isFinishing || isDestroyed) return@postDelayed
            val script = """
                (function () {
                    try {
                        var active = document.activeElement;
                        if (active && (active.id === 'Input_Username' || active.id === 'Input_Password') && active.blur) {
                            active.blur();
                            return '1';
                        }
                        return '0';
                    } catch (e) {
                        return '0';
                    }
                })()
            """.trimIndent()
            try {
                webView.evaluateJavascript(script) { result ->
                    if (result?.contains("1") == true) {
                        try {
                            autofillManager?.cancel()
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }, AUTOFILL_RESET_DELAY_MS)
    }

    private fun finishWithSuccess(storageValue: String) {
        if (finished) return
        finished = true
        setResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(EXTRA_REQUEST_TOKEN, requestToken)
                .putExtra(EXTRA_STORAGE_VALUE, storageValue)
        )
        finish()
    }

    private fun finishWithFailure(name: String, message: String) {
        if (finished) return
        finished = true
        setResult(
            Activity.RESULT_CANCELED,
            Intent()
                .putExtra(EXTRA_REQUEST_TOKEN, requestToken)
                .putExtra(EXTRA_ERROR_NAME, name)
                .putExtra(EXTRA_ERROR_MESSAGE, message)
        )
        finish()
    }

    private fun parseJavascriptString(result: String?): String? {
        if (result.isNullOrBlank() || result == "null") return null
        return try {
            JSONTokener(result).nextValue() as? String
        } catch (_: Exception) {
            null
        }
    }

    private fun parseConfig(intent: Intent): LoginConfig? {
        val loginUrl = intent.getStringExtra(EXTRA_LOGIN_URL).orEmpty()
        val authOrigin = intent.getStringExtra(EXTRA_AUTH_ORIGIN).orEmpty()
        val storageKey = intent.getStringExtra(EXTRA_STORAGE_KEY).orEmpty()
        if (loginUrl.isBlank() || authOrigin.isBlank() || storageKey.isBlank()) return null
        if (!BridgeOrigins.isAllowedAuthUrl(loginUrl) || !BridgeOrigins.isAllowedAuthOrigin(authOrigin)) return null

        val freshness = if (intent.getBooleanExtra(EXTRA_HAS_FRESHNESS, false)) {
            LoginFreshness(
                timestampField = intent.getStringExtra(EXTRA_TIMESTAMP_FIELD).orEmpty(),
                minTimestamp = intent.getDoubleExtra(EXTRA_MIN_TIMESTAMP, 0.0),
            )
        } else {
            null
        }
        return LoginConfig(
            loginUrl = loginUrl,
            authOrigin = authOrigin,
            storageKey = storageKey,
            freshness = freshness,
            timeoutMs = intent.getLongExtra(EXTRA_TIMEOUT_MS, LOGIN_TIMEOUT_MS),
        )
    }

    private fun buildAuthCaptureScript(storageKey: String): String {
        val keyLiteral = JSONObject.quote(storageKey)
        return """
            (function () {
                try {
                    var key = $keyLiteral;
                    var capKey = '__bred_auth_capture';
                    var origSetItem = Storage.prototype.setItem;
                    if (!origSetItem || origSetItem.__bredWrapped) return;
                    var wrapped = function (k, v) {
                        try {
                            if (this === window.localStorage && String(k) === key) {
                                try { window.sessionStorage.setItem(capKey, String(v)); } catch (e) {}
                            }
                        } catch (e) {}
                        return origSetItem.apply(this, arguments);
                    };
                    wrapped.__bredWrapped = true;
                    Storage.prototype.setItem = wrapped;
                } catch (e) {}
            })();
        """.trimIndent()
    }

    companion object {
        const val EXTRA_REQUEST_TOKEN = "login_request_token"
        const val EXTRA_STORAGE_VALUE = "storage_value"
        const val EXTRA_ERROR_NAME = "error_name"
        const val EXTRA_ERROR_MESSAGE = "error_message"

        private const val EXTRA_LOGIN_URL = "login_url"
        private const val EXTRA_AUTH_ORIGIN = "auth_origin"
        private const val EXTRA_STORAGE_KEY = "storage_key"
        private const val EXTRA_TIMESTAMP_FIELD = "freshness_timestamp_field"
        private const val EXTRA_MIN_TIMESTAMP = "freshness_min_timestamp"
        private const val EXTRA_HAS_FRESHNESS = "has_freshness"
        private const val EXTRA_TIMEOUT_MS = "timeout_ms"
        private const val POLL_INTERVAL_MS = 300L
        private const val AUTOFILL_RESET_DELAY_MS = 200L

        private var current: WeakReference<LoginActivity>? = null

        fun createIntent(context: Context, config: LoginConfig, requestToken: String): Intent {
            return Intent(context, LoginActivity::class.java).apply {
                putExtra(EXTRA_REQUEST_TOKEN, requestToken)
                putExtra(EXTRA_LOGIN_URL, config.loginUrl)
                putExtra(EXTRA_AUTH_ORIGIN, config.authOrigin)
                putExtra(EXTRA_STORAGE_KEY, config.storageKey)
                putExtra(EXTRA_HAS_FRESHNESS, config.freshness != null)
                config.freshness?.let { freshness ->
                    putExtra(EXTRA_TIMESTAMP_FIELD, freshness.timestampField)
                    putExtra(EXTRA_MIN_TIMESTAMP, freshness.minTimestamp)
                }
                putExtra(EXTRA_TIMEOUT_MS, config.timeoutMs)
            }
        }

        fun cancelCurrent() {
            val activity = current?.get() ?: return
            activity.runOnUiThread {
                activity.finishWithFailure("LoginCancelledError", "Login cancelled.")
            }
        }
    }
}

// Только пассивные подсказки для системного автозаполнения: без кликов,
// фокуса, валидации, таймеров и вмешательства в отправку формы.
private const val LOGIN_AUTOFILL_SCRIPT = """
    (function () {
        try {
            var user = document.getElementById('Input_Username');
            var pass = document.getElementById('Input_Password');
            if (user) {
                if (!user.hasAttribute('required')) user.setAttribute('required', '');
                user.setAttribute('autocomplete', 'username');
                user.setAttribute('autocapitalize', 'none');
                user.setAttribute('autocorrect', 'off');
                user.setAttribute('spellcheck', 'false');
                user.setAttribute('enterkeyhint', 'next');
            }
            if (pass) {
                if (!pass.hasAttribute('required')) pass.setAttribute('required', '');
                pass.setAttribute('autocomplete', 'current-password');
                pass.setAttribute('autocapitalize', 'none');
                pass.setAttribute('autocorrect', 'off');
                pass.setAttribute('spellcheck', 'false');
                pass.setAttribute('enterkeyhint', 'go');
            }
        } catch (e) {}
    })();
"""
