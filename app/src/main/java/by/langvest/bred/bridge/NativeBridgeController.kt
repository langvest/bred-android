package by.langvest.bred.bridge

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import by.langvest.bred.R
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

class NativeBridgeController(
    private val activity: Activity,
    private val webView: WebView,
    private val allowedPwaOrigins: Set<String>,
    private val appVersion: String,
    userAgent: String,
    private val launchLogin: (Intent) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newCachedThreadPool()
    private val httpTransport = HttpTransport(userAgent)
    private val nativeTts = NativeTts(activity)
    private var activeLogin: ActiveLogin? = null
    private var attached = false
    private var destroyed = false

    private data class ActiveLogin(
        val id: String,
        val replyProxy: JavaScriptReplyProxy,
        val token: String,
    )

    fun attach() {
        if (attached || destroyed) return
        attached = true

        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
        ) {
            Toast.makeText(activity.applicationContext, R.string.webview_unsupported, Toast.LENGTH_LONG).show()
            return
        }

        WebViewCompat.addDocumentStartJavaScript(
            webView,
            BridgeShim.build(appVersion),
            allowedPwaOrigins
        )

        WebViewCompat.addWebMessageListener(
            webView,
            NATIVE_OBJECT_NAME,
            allowedPwaOrigins,
            object : WebViewCompat.WebMessageListener {
                override fun onPostMessage(
                    view: WebView,
                    message: WebMessageCompat,
                    sourceOrigin: Uri,
                    isMainFrame: Boolean,
                    replyProxy: JavaScriptReplyProxy,
                ) {
                    handleMessage(message, sourceOrigin, isMainFrame, replyProxy)
                }
            }
        )
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        val current = activeLogin
        activeLogin = null
        try {
            if (current != null) LoginActivity.cancelCurrent()
        } catch (_: Exception) {
        }
        nativeTts.destroy()
        mainHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
    }

    private fun handleMessage(
        message: WebMessageCompat,
        sourceOrigin: Uri,
        isMainFrame: Boolean,
        replyProxy: JavaScriptReplyProxy,
    ) {
        if (destroyed || !isMainFrame) return

        val origin = BridgeOrigins.normalizeOrigin(sourceOrigin.toString()) ?: return
        if (origin !in allowedPwaOrigins) return

        val raw = try {
            message.data
        } catch (_: Exception) {
            null
        } ?: return

        val request = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        if (request.optString("kind") != "request") return

        val type = request.optString("type", "")
        val id = request.optString("id", "")
        if (type.isBlank() || id.isBlank()) return

        when (type) {
            "PING" -> replySuccess(replyProxy, type, id, pingData())
            "FETCH" -> handleFetch(id, request.optJSONObject("payload"), replyProxy)
            "LOGIN" -> handleLogin(id, request.optJSONObject("payload"), replyProxy)
            "LOGIN_CANCEL" -> handleLoginCancel(id, replyProxy)
            "TTS_SPEAK" -> handleTtsSpeak(id, request.optJSONObject("payload"), replyProxy)
            "TTS_STOP" -> handleTtsStop(id, replyProxy)
            else -> replyFailure(replyProxy, type, id, "UnknownCommand", "Unknown bridge command: $type")
        }
    }

    private fun pingData(): JSONObject = JSONObject()
        .put("version", appVersion)
        .put("type", "native")
        .put("loginWindow", "bridge")
        .put("supportsMetaUpdate", false)
        .put("supportsTts", true)

    private fun handleTtsSpeak(id: String, payload: JSONObject?, replyProxy: JavaScriptReplyProxy) {
        val text = payload?.optString("text", "")?.trim().orEmpty()
        if (text.isEmpty()) {
            replyFailure(replyProxy, "TTS_SPEAK", id, "InvalidPayload", "TTS_SPEAK: text is required.")
            return
        }
        nativeTts.speak(text)
        replySuccess(replyProxy, "TTS_SPEAK", id, null)
    }

    private fun handleTtsStop(id: String, replyProxy: JavaScriptReplyProxy) {
        nativeTts.stop()
        replySuccess(replyProxy, "TTS_STOP", id, null)
    }

    private fun handleFetch(id: String, payload: JSONObject?, replyProxy: JavaScriptReplyProxy) {
        val actualPayload = payload ?: JSONObject()
        executor.execute {
            when (val outcome = httpTransport.fetch(actualPayload)) {
                is BridgeOutcome.Success -> replySuccess(replyProxy, "FETCH", id, outcome.data)
                is BridgeOutcome.Failure -> replyFailure(replyProxy, "FETCH", id, outcome.name, outcome.message)
            }
        }
    }

    private fun handleLogin(id: String, payload: JSONObject?, replyProxy: JavaScriptReplyProxy) {
        val config = try {
            parseLoginConfig(payload)
        } catch (e: BridgeFailure) {
            replyFailure(replyProxy, "LOGIN", id, e.errorName, e.message)
            return
        }

        activeLogin?.let { previous ->
            activeLogin = null
            LoginActivity.cancelCurrent()
            replyFailure(previous.replyProxy, "LOGIN", previous.id, "LoginCancelledError", "Login window was closed.")
        }

        if (destroyed || activity.isFinishing || activity.isDestroyed) {
            replyFailure(replyProxy, "LOGIN", id, "LoginWindowError", "Activity is not available.")
            return
        }

        val token = UUID.randomUUID().toString()
        activeLogin = ActiveLogin(id, replyProxy, token)
        try {
            launchLogin(LoginActivity.createIntent(activity, config, token))
        } catch (e: Exception) {
            activeLogin = null
            replyFailure(
                replyProxy,
                "LOGIN",
                id,
                "LoginWindowError",
                "Could not open login window: ${e.message ?: "unknown error"}"
            )
        }
    }

    private fun handleLoginCancel(cancelId: String, replyProxy: JavaScriptReplyProxy) {
        val current = activeLogin
        if (current != null && current.id == cancelId) {
            activeLogin = null
            LoginActivity.cancelCurrent()
        }
        replySuccess(replyProxy, "LOGIN_CANCEL", cancelId, null)
    }

    fun onLoginResult(resultCode: Int, data: Intent?) {
        val current = activeLogin ?: return
        val token = data?.getStringExtra(LoginActivity.EXTRA_REQUEST_TOKEN)
        if (token != null && token != current.token) return

        activeLogin = null
        if (resultCode == Activity.RESULT_OK) {
            val raw = data?.getStringExtra(LoginActivity.EXTRA_STORAGE_VALUE)
            if (raw != null) {
                replySuccess(current.replyProxy, "LOGIN", current.id, JSONObject().put("storageValue", raw))
            } else {
                replyFailure(current.replyProxy, "LOGIN", current.id, "LoginError", "Could not read login result.")
            }
            return
        }

        val name = data?.getStringExtra(LoginActivity.EXTRA_ERROR_NAME) ?: "LoginCancelledError"
        val message = data?.getStringExtra(LoginActivity.EXTRA_ERROR_MESSAGE) ?: "Login window was closed."
        replyFailure(current.replyProxy, "LOGIN", current.id, name, message)
    }

    private fun replySuccess(
        replyProxy: JavaScriptReplyProxy,
        type: String,
        id: String,
        data: JSONObject?,
    ) {
        val response = JSONObject()
            .put("kind", "response")
            .put("type", type)
            .put("id", id)
            .put("ok", true)
        response.put("data", data ?: JSONObject.NULL)
        postResponse(replyProxy, response)
    }

    private fun replyFailure(
        replyProxy: JavaScriptReplyProxy,
        type: String,
        id: String,
        name: String,
        message: String,
    ) {
        val error = JSONObject()
            .put("name", name)
            .put("message", message)
        val response = JSONObject()
            .put("kind", "response")
            .put("type", type)
            .put("id", id)
            .put("ok", false)
            .put("error", error)
        postResponse(replyProxy, response)
    }

    private fun postResponse(replyProxy: JavaScriptReplyProxy, response: JSONObject) {
        val payload = response.toString()
        mainHandler.post {
            if (destroyed) return@post
            try {
                replyProxy.postMessage(payload)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val NATIVE_OBJECT_NAME = "BredNativeBridge"
    }
}
