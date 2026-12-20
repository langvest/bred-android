package by.langvest.bred.bridge

import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class HttpTransport(
    private val userAgent: String,
) {
    private val baseClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    fun fetch(payload: JSONObject): BridgeOutcome {
        val url = payload.optString("url", "")
        if (url.isBlank()) {
            return BridgeOutcome.Failure("OriginError", "FETCH: url is required.")
        }
        if (!BridgeOrigins.isAllowedFetchUrl(url)) {
            return BridgeOutcome.Failure("OriginError", "FETCH: URL is not in the allowlist: $url")
        }

        val method = payload.optString("method", "GET").uppercase()
        if (method !in ALLOWED_METHODS) {
            return BridgeOutcome.Failure("FetchConfigError", "FETCH: unsupported method: $method")
        }

        val timeoutMs = BridgeRules.jsonNumber(payload.opt("timeout"))
            ?.takeIf { it > 0 }
            ?.toLong()
            ?: DEFAULT_TIMEOUT_MS

        val headersBuilder = Headers.Builder()
        var contentType: String? = null
        var hasUserAgent = false
        val headersObj = payload.optJSONObject("headers")
        if (headersObj != null) {
            val keys = headersObj.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                if (name.equals("Cookie", ignoreCase = true) || name.equals("Cookie2", ignoreCase = true)) {
                    continue
                }
                val rawValue = headersObj.opt(name)
                if (rawValue == null || rawValue == JSONObject.NULL) continue
                val value = rawValue.toString()
                if (name.equals("Content-Type", ignoreCase = true)) {
                    contentType = value
                }
                if (name.equals("User-Agent", ignoreCase = true)) {
                    hasUserAgent = true
                }
                try {
                    headersBuilder.add(name, value)
                } catch (_: IllegalArgumentException) {
                    return BridgeOutcome.Failure("FetchConfigError", "FETCH: invalid header: $name")
                }
            }
        }
        // Official endpoints reject the default OkHttp User-Agent with an nginx 502.
        // Behave like the WebView/browser request path and send its real User-Agent.
        if (!hasUserAgent && userAgent.isNotBlank()) {
            headersBuilder.set("User-Agent", userAgent)
        }

        val rawBody = if (payload.has("body") && !payload.isNull("body")) {
            payload.optString("body", "")
        } else {
            null
        }
        val mediaType = (contentType ?: "application/json; charset=utf-8").toMediaTypeOrNull()
        val needsBody = method == "POST" || method == "PUT" || method == "PATCH" ||
            (method == "DELETE" && rawBody != null)
        val requestBody: RequestBody? = if (needsBody) {
            (rawBody ?: "").toRequestBody(mediaType)
        } else {
            null
        }

        val request = try {
            Request.Builder()
                .url(url)
                .headers(headersBuilder.build())
                .method(method, requestBody)
                .build()
        } catch (e: IllegalArgumentException) {
            return BridgeOutcome.Failure("FetchConfigError", "FETCH: invalid request: ${e.message}")
        }

        return try {
            val call = baseClient.newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            call.execute().use { response ->
                val finalUrl = response.request.url.toString()
                if (!BridgeOrigins.isAllowedFetchUrl(finalUrl)) {
                    return BridgeOutcome.Failure(
                        "OriginError",
                        "FETCH: redirect target is not in the allowlist: $finalUrl"
                    )
                }

                val responseHeaders = JSONObject()
                for (name in response.headers.names()) {
                    responseHeaders.put(
                        name.lowercase(),
                        response.headers.values(name).joinToString(", ")
                    )
                }

                val data = JSONObject()
                    .put("url", finalUrl)
                    .put("redirected", response.priorResponse != null)
                    .put("status", response.code)
                    .put("statusText", response.message)
                    .put("type", "basic")
                    .put("headers", responseHeaders)
                    .put("body", response.body?.string().orEmpty())

                BridgeOutcome.Success(data)
            }
        } catch (_: SocketTimeoutException) {
            BridgeOutcome.Failure("FetchTimeoutError", "FETCH timed out after $timeoutMs ms.")
        } catch (_: InterruptedIOException) {
            BridgeOutcome.Failure("FetchTimeoutError", "FETCH timed out after $timeoutMs ms.")
        } catch (e: UnknownHostException) {
            BridgeOutcome.Failure("NetworkError", "FETCH network error: ${e.message ?: "unknown host"}")
        } catch (e: IOException) {
            BridgeOutcome.Failure("NetworkError", "FETCH network error: ${e.message ?: "I/O error"}")
        } catch (e: Exception) {
            BridgeOutcome.Failure("NetworkError", "FETCH failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 30_000L
        private val ALLOWED_METHODS = setOf("GET", "POST", "PUT", "DELETE", "PATCH")
    }
}
